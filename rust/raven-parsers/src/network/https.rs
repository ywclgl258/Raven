//! Public reads and external HTTPS exchanges. Android selects a direct route or an HTTP tunnel,
//! ordered addresses and its application trust roots. Redirects are never followed
//! here: each next hop must go through the host's origin and cookie guards.
use crate::{put_text, wire::Reader};
use jni::{
    objects::{JByteArray, JClass, JObject},
    sys::{jbyteArray, jint, jlong},
    JNIEnv,
};
use reqwest::{
    header::{HeaderMap, HeaderName, HeaderValue},
    Certificate, Client, Method, Url, Version,
};
use std::{
    collections::{HashMap, VecDeque},
    net::{IpAddr, SocketAddr},
    panic::{catch_unwind, AssertUnwindSafe},
    ptr::null_mut,
    sync::atomic::{AtomicU64, Ordering},
    sync::{Arc, Mutex, OnceLock},
    time::Duration,
};
use tokio::{
    runtime::{Builder, Runtime},
    sync::mpsc,
    task::JoinHandle,
};

pub(super) const MAX_PACKET: usize = 256 * 1024;
pub(super) const MAX_ROOTS: usize = 4 << 20;
pub(super) const MAX_BODY: usize = 32 << 20;
/// One delivered body block; the queue bounds how far the native read runs ahead.
pub(super) const DELIVERY_BLOCK: usize = 64 * 1024;
pub(super) const STREAM_QUEUE: usize = 4;
pub(super) const STREAM_WAIT_LIMIT_MS: u64 = 5_000;
static RUNTIME: OnceLock<Result<Runtime, std::io::Error>> = OnceLock::new();
pub(super) static ROOTS: OnceLock<Vec<Certificate>> = OnceLock::new();
static POOL: Mutex<VecDeque<(Route, Client)>> = Mutex::new(VecDeque::new());
/// The network generation of the newest route the host resolved for us.
pub(super) static CURRENT_GENERATION: AtomicU64 = AtomicU64::new(1);

pub(super) fn current_generation() -> u64 {
    CURRENT_GENERATION.load(Ordering::SeqCst)
}

pub(super) fn next_generation() -> u64 {
    CURRENT_GENERATION.fetch_add(1, Ordering::SeqCst) + 1
}

pub(super) fn evict_older_generations() {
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
    body: Vec<u8>,
    route: Route,
    read_ms: u64,
    limit: usize,
    follow: bool,
    retry: bool,
    total_ms: u64,
}

fn public_header(name: &str) -> bool {
    matches!(
        name,
        "accept"
            | "accept-language"
            | "accept-encoding"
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
            | "range"
            | "if-range"
            | "sec-gpc"
    )
}

fn parse(input: Reader<'_>) -> Option<Read> {
    parse_request(input, None)
}

fn parse_exchange(input: Reader<'_>, body: Vec<u8>) -> Option<Read> {
    if input.0.len() > MAX_PACKET || body.len() > MAX_BODY {
        return None;
    }
    parse_request(input, Some(body))
}

fn parse_request(mut input: Reader<'_>, body: Option<Vec<u8>>) -> Option<Read> {
    let external = body.is_some();
    let body = body.unwrap_or_default();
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
        "POST" if external => Method::POST,
        "PUT" if external => Method::PUT,
        "DELETE" if external => Method::DELETE,
        "PROPFIND" if external => Method::from_bytes(b"PROPFIND").ok()?,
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
    let generation = u64::try_from(input.long()?).ok()?;
    if connect_ms == 0 || read_ms == 0 || limit > (32 << 20) {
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
        let mut value = HeaderValue::from_str(input.text()?).ok()?;
        let exchange_header = external
            && matches!(
                name.as_str(),
                "authorization" | "content-type" | "depth" | "if-match" | "if-unmodified-since"
            );
        if !(public_header(name.as_str()) || exchange_header)
            || (matches!(name.as_str(), "range" | "if-range" | "accept-encoding" | "authorization" | "content-type")
                && headers.contains_key(&name))
            // Explicit compression needs caller-controlled decoding. Media reads use identity.
            || (name == "accept-encoding" && !value.as_bytes().eq_ignore_ascii_case(b"identity"))
        {
            return None;
        }
        if name == "authorization" {
            value.set_sensitive(true);
        }
        headers.try_append(name, value).ok()?;
    }
    if headers.contains_key("if-range") && !headers.contains_key("range") {
        return None;
    }
    let total_ms = u64::try_from(input.int()?).ok()?;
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
        body,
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
        total_ms,
    })
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(super) enum Failure {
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

pub(super) fn network_error(error: reqwest::Error) -> Failure {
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
    decode_roots(env, data)
}

fn decode_roots(env: &JNIEnv<'_>, data: JByteArray<'_>) -> Option<&'static [Certificate]> {
    if let Some(roots) = ROOTS.get() {
        return Some(roots);
    }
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
    let client = route_builder(&route, roots)?
        .https_only(true)
        .build()
        .map_err(|_| Failure::Setup)?;
    pool.push_front((route, client.clone()));
    pool.truncate(24);
    Ok(client)
}

// Routes share connections across anonymous scopes. Never install a cookie store here.
fn route_builder(route: &Route, roots: &[Certificate]) -> Result<reqwest::ClientBuilder, Failure> {
    let mut builder = Client::builder()
        .no_proxy()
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
    Ok(builder)
}

async fn send(client: &Client, read: &Read) -> Result<reqwest::Response, Failure> {
    let stall = Duration::from_millis(read.read_ms);
    let request = client
        .request(read.method.clone(), read.url.clone())
        .headers(read.headers.clone());
    let request = if read.body.is_empty() {
        request
    } else {
        request.body(read.body.clone())
    };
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

/// One response head together with the still-unread body stream.
struct Opened {
    code: u16,
    h2: bool,
    headers: Vec<u8>,
    body: Option<Body>,
}

/// A decoded response body read chunk by chunk behind a per-chunk stall timeout.
struct Body {
    response: reqwest::Response,
    stall: Duration,
    limit: usize,
    read: usize,
}

impl Body {
    async fn next_chunk(
        &mut self,
        deadline: Option<std::time::Instant>,
    ) -> Result<Option<Vec<u8>>, Failure> {
        let mut stall = self.stall;
        if let Some(deadline) = deadline {
            let now = std::time::Instant::now();
            if now >= deadline {
                return Err(Failure::Cancelled);
            }
            stall = stall.min(deadline - now);
        }
        let chunk = tokio::time::timeout(stall, self.response.chunk())
            .await
            .map_err(|_| match deadline {
                Some(deadline) if std::time::Instant::now() >= deadline => Failure::Cancelled,
                _ => Failure::Timeout,
            })?
            .map_err(network_error)?;
        match chunk {
            Some(bytes) => {
                if self.limit > 0 && bytes.len() > self.limit - self.read {
                    return Err(Failure::Limit);
                }
                self.read += bytes.len();
                Ok(Some(bytes.to_vec()))
            }
            None => Ok(None),
        }
    }
}

/// Sends the request and parses the response head. A redirect or a HEAD response carries no body.
async fn open_response(client: Client, read: Read) -> Result<Opened, Failure> {
    let head = read.method == Method::HEAD;
    let response = retry_loop(&read, |_| send(&client, &read)).await?;
    let code = response.status().as_u16();
    let h2 = response.version() == Version::HTTP_2;
    let mut headers = Vec::new();
    for (key, value) in response.headers() {
        put_text(&mut headers, key.as_str());
        let value = std::str::from_utf8(value.as_bytes()).map_err(|_| Failure::Network)?;
        put_text(&mut headers, value);
        if headers.len() > MAX_PACKET {
            return Err(Failure::Limit);
        }
    }
    let redirect = read.follow
        && matches!(code, 300..=303 | 307 | 308)
        && response.headers().contains_key("location");
    let body = if head || redirect || matches!(code, 100..=199 | 204 | 205 | 304) {
        None
    } else {
        if read.limit > 0
            && response
                .content_length()
                .is_some_and(|size| size > read.limit as u64)
        {
            return Err(Failure::Limit);
        }
        Some(Body {
            response,
            stall: Duration::from_millis(read.read_ms),
            limit: read.limit,
            read: 0,
        })
    };
    Ok(Opened {
        code,
        h2,
        headers,
        body,
    })
}

#[cfg(test)]
struct Response {
    code: u16,
    headers: Vec<u8>,
    body: Vec<u8>,
}

/// Test-only collector over the same head/body path the streaming producer uses.
#[cfg(test)]
async fn exchange(client: Client, read: Read) -> Result<Response, Failure> {
    let opened = open_response(client, read).await?;
    let mut body = Vec::new();
    if let Some(mut stream) = opened.body {
        while let Some(chunk) = stream.next_chunk(None).await? {
            body.extend_from_slice(&chunk);
        }
    }
    Ok(Response {
        code: opened.code,
        headers: opened.headers,
        body,
    })
}

pub(super) fn runtime() -> Result<&'static Runtime, Failure> {
    RUNTIME
        .get_or_init(|| {
            Builder::new_multi_thread()
                .worker_threads(2)
                .thread_name("raven-https")
                .enable_all()
                .build()
        })
        .as_ref()
        .map_err(|_| Failure::Setup)
}

/// An event pulled from one native read stream. The tags match the Kotlin decoder.
#[derive(Debug, Clone)]
pub(super) enum Event {
    Pending,
    Head {
        code: u16,
        h2: bool,
        headers: Vec<u8>,
    },
    HeadV2 {
        code: u16,
        h2: bool,
        peer: String,
        headers: Vec<u8>,
    },
    Chunk(Vec<u8>),
    Done,
    Failed(Failure),
}

impl Event {
    pub(super) fn terminal(&self) -> bool {
        matches!(self, Event::Done | Event::Failed(_))
    }
}

pub(super) struct Stream {
    pub(super) events: Mutex<Option<mpsc::Receiver<Event>>>,
    /// The terminal outcome travels outside the queue, so a paused consumer cannot hide it.
    pub(super) terminal: Arc<Mutex<Option<Event>>>,
    pub(super) task: JoinHandle<()>,
}

static STREAMS: OnceLock<Mutex<HashMap<u64, Arc<Stream>>>> = OnceLock::new();
pub(super) static NEXT_STREAM_ID: AtomicU64 = AtomicU64::new(1);

pub(super) fn streams() -> &'static Mutex<HashMap<u64, Arc<Stream>>> {
    STREAMS.get_or_init(|| Mutex::new(HashMap::new()))
}

/// Records the read outcome once. A stream aborted by its host is a cancelled read.
pub(super) struct Finish {
    recorded: bool,
}

impl Finish {
    pub(super) fn new() -> Self {
        Self { recorded: false }
    }

    pub(super) fn record(mut self, result: Result<(), Failure>) {
        self.recorded = true;
        record_stream(result);
    }
}

impl Drop for Finish {
    fn drop(&mut self) {
        if !self.recorded {
            record_stream(Err(Failure::Cancelled));
        }
    }
}

fn record_stream(result: Result<(), Failure>) {
    #[cfg(feature = "device-metrics")]
    {
        crate::device_metrics::record(811, result.is_ok());
        if let Err(error) = result {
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
    #[cfg(not(feature = "device-metrics"))]
    let _ = result;
}

pub(super) fn blocks(chunk: &[u8]) -> impl Iterator<Item = &[u8]> {
    chunk.chunks(DELIVERY_BLOCK)
}

/// Sends one event, honouring the read budget even when the queue is full.
pub(super) async fn send_event(
    tx: &mpsc::Sender<Event>,
    event: Event,
    deadline: Option<std::time::Instant>,
) -> Result<(), Failure> {
    match deadline {
        Some(deadline) => {
            let remaining = deadline
                .checked_duration_since(std::time::Instant::now())
                .ok_or(Failure::Cancelled)?;
            tokio::time::timeout(remaining, tx.send(event))
                .await
                .map_err(|_| Failure::Cancelled)?
                .map_err(|_| Failure::Cancelled)
        }
        None => tx.send(event).await.map_err(|_| Failure::Cancelled),
    }
}

async fn produce(client: Client, read: Read, tx: &mpsc::Sender<Event>) -> Result<(), Failure> {
    // The host's call timeout covers the whole read, including the time spent consuming the body.
    let total_ms = read.total_ms;
    let read_ms = read.read_ms;
    let deadline =
        (total_ms > 0).then(|| std::time::Instant::now() + Duration::from_millis(total_ms));
    // When the per-chunk read timeout is already the tighter bound, let it report Timeout.
    let opened = if total_ms > 0 && total_ms < read_ms {
        let remaining = deadline
            .and_then(|deadline| deadline.checked_duration_since(std::time::Instant::now()))
            .ok_or(Failure::Cancelled)?;
        tokio::time::timeout(remaining, open_response(client, read))
            .await
            .map_err(|_| Failure::Cancelled)??
    } else {
        open_response(client, read).await?
    };
    if deadline.is_some_and(|deadline| std::time::Instant::now() >= deadline) {
        return Err(Failure::Cancelled);
    }
    send_event(
        tx,
        Event::Head {
            code: opened.code,
            h2: opened.h2,
            headers: opened.headers,
        },
        deadline,
    )
    .await?;
    if let Some(mut body) = opened.body {
        while let Some(chunk) = body.next_chunk(deadline).await? {
            for block in blocks(&chunk) {
                send_event(tx, Event::Chunk(block.to_vec()), deadline).await?;
            }
        }
    }
    Ok(())
}

fn spawn_stream(
    runtime: &Runtime,
    read: Read,
    roots: &'static [Certificate],
    client: Option<Client>,
) -> u64 {
    let (tx, rx) = mpsc::channel::<Event>(STREAM_QUEUE);
    let terminal = Arc::new(Mutex::new(None));
    let slot = terminal.clone();
    let finish = Finish::new();
    let task = runtime.spawn(async move {
        let result = match client {
            Some(client) => produce(client, read, &tx).await,
            None => match client_for(&read.route, roots) {
                Ok(client) => produce(client, read, &tx).await,
                Err(failure) => Err(failure),
            },
        };
        let outcome = match result {
            Ok(()) => Event::Done,
            Err(failure) => Event::Failed(failure),
        };
        *slot.lock().unwrap_or_else(|poisoned| poisoned.into_inner()) = Some(outcome);
        finish.record(result);
    });
    let id = NEXT_STREAM_ID.fetch_add(1, Ordering::SeqCst);
    streams()
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner())
        .insert(
            id,
            Arc::new(Stream {
                events: Mutex::new(Some(rx)),
                terminal,
                task,
            }),
        );
    id
}

fn pull(stream: &Stream, wait_ms: u64) -> Event {
    let Ok(runtime) = runtime() else {
        return Event::Failed(Failure::Setup);
    };
    let mut guard = stream
        .events
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner());
    let Some(receiver) = guard.as_mut() else {
        return Event::Failed(Failure::Cancelled);
    };
    match runtime.block_on(async {
        tokio::time::timeout(Duration::from_millis(wait_ms), receiver.recv()).await
    }) {
        Err(_) => Event::Pending,
        Ok(Some(event)) => event,
        Ok(None) => {
            *guard = None;
            // The producer stores its outcome outside the queue, so a full queue cannot hide it.
            stream
                .terminal
                .lock()
                .unwrap_or_else(|poisoned| poisoned.into_inner())
                .clone()
                .unwrap_or(Event::Failed(Failure::Cancelled))
        }
    }
}

/// Test-only access to one live stream, so a test can observe the background task itself.
#[cfg(test)]
fn stream_handle(id: u64) -> Option<Arc<Stream>> {
    streams()
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner())
        .get(&id)
        .cloned()
}

pub(super) fn next_event(id: u64, wait_ms: u64) -> Option<Event> {
    let stream = streams()
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner())
        .get(&id)
        .cloned()?;
    let event = pull(&stream, wait_ms);
    if event.terminal() {
        streams()
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner())
            .remove(&id);
    }
    Some(event)
}

pub(super) fn close_stream(id: u64) {
    let removed = streams()
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner())
        .remove(&id);
    if let Some(stream) = removed {
        stream.task.abort();
    }
}

pub(super) fn encode_event(event: &Event) -> Vec<u8> {
    match event {
        Event::Pending => vec![0],
        Event::Head { code, h2, headers } => {
            let mut out = Vec::with_capacity(6 + headers.len());
            out.push(1);
            out.extend_from_slice(&i32::from(*code).to_be_bytes());
            out.push(u8::from(*h2));
            out.extend_from_slice(headers);
            out
        }
        Event::HeadV2 {
            code,
            h2,
            peer,
            headers,
        } => {
            let mut out = Vec::with_capacity(10 + peer.len() + headers.len());
            out.push(5);
            out.extend_from_slice(&i32::from(*code).to_be_bytes());
            out.push(u8::from(*h2));
            put_text(&mut out, peer);
            out.extend_from_slice(headers);
            out
        }
        Event::Chunk(bytes) => {
            let mut out = Vec::with_capacity(1 + bytes.len());
            out.push(2);
            out.extend_from_slice(bytes);
            out
        }
        Event::Done => vec![3],
        Event::Failed(failure) => {
            let code = match failure {
                Failure::Timeout => 0,
                Failure::Cancelled => 1,
                Failure::Limit => 2,
                Failure::Network | Failure::Connect => 3,
                Failure::Tls => 4,
                Failure::Setup => 5,
            };
            vec![4, code]
        }
    }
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

pub(super) fn throw_failure(env: &mut JNIEnv<'_>, error: Failure) {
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
}

/// Opens one native read stream and returns its handle. Zero means ineligible before dispatch.
#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_network_NativePublicHttp_openV1(
    mut env: JNIEnv<'_>,
    bridge: JObject<'_>,
    packet: JByteArray<'_>,
) -> jlong {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<Option<u64>, Failure> {
        if bridge.is_null() || packet.is_null() || env.exception_check().unwrap_or(true) {
            return Err(Failure::Setup);
        }
        let length = env.get_array_length(&packet).map_err(|_| Failure::Setup)?;
        if !(1..=MAX_PACKET as i32).contains(&length) {
            return Ok(None);
        }
        let bytes = env
            .convert_byte_array(&packet)
            .map_err(|_| Failure::Setup)?;
        let Some(read) = parse(Reader(&bytes)) else {
            return Ok(None);
        };
        let roots = load_roots(&mut env, &bridge).ok_or(Failure::Setup)?;
        let runtime = runtime()?;
        Ok(Some(spawn_stream(runtime, read, roots, None)))
    }));
    match result {
        Ok(Ok(Some(id))) => id as jlong,
        Ok(Ok(None)) => 0,
        Ok(Err(error)) => {
            throw_failure(&mut env, error);
            0
        }
        Err(_) => {
            throw_failure(&mut env, Failure::Setup);
            0
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_network_NativePublicHttp_openExchangeV1(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    packet: JByteArray<'_>,
    roots: JByteArray<'_>,
    body: JByteArray<'_>,
) -> jlong {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<jlong, Failure> {
        if packet.is_null()
            || body.is_null()
            || roots.is_null()
            || env.exception_check().unwrap_or(true)
        {
            return Err(Failure::Setup);
        }
        let length = env.get_array_length(&packet).map_err(|_| Failure::Setup)?;
        let size = env.get_array_length(&body).map_err(|_| Failure::Setup)?;
        if !(1..=MAX_PACKET as i32).contains(&length) || !(0..=MAX_BODY as i32).contains(&size) {
            return Ok(0);
        }
        let bytes = env.convert_byte_array(packet).map_err(|_| Failure::Setup)?;
        let body = env.convert_byte_array(body).map_err(|_| Failure::Setup)?;
        let Some(read) = parse_exchange(Reader(&bytes), body) else {
            return Ok(0);
        };
        let roots = decode_roots(&env, roots).ok_or(Failure::Setup)?;
        Ok(spawn_stream(runtime()?, read, roots, None) as jlong)
    }));
    match result.unwrap_or(Err(Failure::Setup)) {
        Ok(id) => id,
        Err(error) => {
            throw_failure(&mut env, error);
            0
        }
    }
}

/// Pulls the next stream event. A null without an exception means the handle is closed.
#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_network_NativePublicHttp_nextV1(
    env: JNIEnv<'_>,
    _bridge: JObject<'_>,
    handle: jlong,
    wait_ms: jint,
) -> jbyteArray {
    let encoded = catch_unwind(AssertUnwindSafe(|| -> Option<Vec<u8>> {
        if handle <= 0 {
            return None;
        }
        let wait = u64::try_from(wait_ms)
            .unwrap_or(0)
            .min(STREAM_WAIT_LIMIT_MS);
        let event = next_event(handle as u64, wait)?;
        Some(encode_event(&event))
    }))
    .ok()
    .flatten();
    let Some(encoded) = encoded else {
        return null_mut();
    };
    env.byte_array_from_slice(&encoded)
        .map(|array| array.into_raw())
        .unwrap_or(null_mut())
}

/// Releases a stream handle and aborts its background read.
#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_network_NativePublicHttp_closeV1(
    _env: JNIEnv<'_>,
    _bridge: JObject<'_>,
    handle: jlong,
) {
    if handle > 0 {
        close_stream(handle as u64);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::put_int;
    use std::io::{Read as _, Write as _};

    // Keep eviction from advancing the generation between request creation and parsing.
    static GENERATION_TEST_LOCK: Mutex<()> = Mutex::new(());

    fn generation_guard() -> std::sync::MutexGuard<'static, ()> {
        GENERATION_TEST_LOCK
            .lock()
            .unwrap_or_else(|e| e.into_inner())
    }

    fn request(url: &str, method: &str, header: &str) -> Vec<u8> {
        request_with_generation(url, method, header, current_generation())
    }

    fn request_with_generation(url: &str, method: &str, header: &str, generation: u64) -> Vec<u8> {
        read_packet(url, method, &[(header, "public")], generation)
    }

    fn read_packet(url: &str, method: &str, headers: &[(&str, &str)], generation: u64) -> Vec<u8> {
        request_packet(url, method, headers, generation, true)
    }

    fn request_packet(
        url: &str,
        method: &str,
        headers: &[(&str, &str)],
        generation: u64,
        retry: bool,
    ) -> Vec<u8> {
        let mut buf = Vec::new();
        put_text(&mut buf, url);
        put_text(&mut buf, method);
        for n in [1000, 1500, 8, 1, i32::from(retry)] {
            put_int(&mut buf, n);
        }
        buf.extend_from_slice(&generation.to_be_bytes());
        put_int(&mut buf, 0);
        put_int(&mut buf, 1);
        put_text(&mut buf, "127.0.0.1");
        put_int(&mut buf, headers.len() as i32);
        for (name, value) in headers {
            put_text(&mut buf, name);
            put_text(&mut buf, value);
        }
        put_int(&mut buf, 0);
        buf
    }

    #[test]
    fn external_exchanges_preserve_explicit_headers_and_disable_write_retries() {
        let _guard = generation_guard();
        let headers = [
            ("Authorization", "Basic abc"),
            ("Content-Type", "application/xml"),
            ("Depth", "0"),
            ("If-Match", "\"v1\""),
        ];
        for method in ["POST", "PUT", "PROPFIND", "DELETE"] {
            let packet = request_packet(
                "https://example.org/",
                method,
                &headers,
                current_generation(),
                false,
            );
            assert!(parse(Reader(&packet)).is_none());
            let read = parse_exchange(Reader(&packet), vec![0, 255]).unwrap();
            assert_eq!(read.method.as_str(), method);
            assert_eq!(read.body, [0, 255]);
            assert!(!read.retry);
            for (name, value) in headers {
                assert_eq!(read.headers[name], value);
            }
            let retry = read_packet(
                "https://example.org/",
                method,
                &headers,
                current_generation(),
            );
            assert!(parse_exchange(Reader(&retry), Vec::new()).is_none());
        }
    }

    #[test]
    fn external_exchanges_reject_unsafe_metadata_and_bodies() {
        let _guard = generation_guard();
        let url = "https://example.org/";
        let packet = |url: &str, method: &str, headers: &[(&str, &str)]| {
            request_packet(url, method, headers, current_generation(), false)
        };
        for invalid in [
            "http://example.org/",
            "https://user:pwd@example.org/",
            "https://example.org/#fragment",
        ] {
            assert!(parse_exchange(Reader(&packet(invalid, "POST", &[])), vec![1]).is_none());
        }
        for name in [
            "Cookie",
            "Host",
            "Content-Length",
            "Transfer-Encoding",
            "Proxy-Authorization",
        ] {
            assert!(
                parse_exchange(Reader(&packet(url, "POST", &[(name, "1")])), vec![1]).is_none()
            );
        }
        for name in ["Authorization", "Content-Type", "Range", "Accept-Encoding"] {
            let duplicate = packet(
                url,
                "POST",
                &[(name, "identity"), (&name.to_lowercase(), "identity")],
            );
            assert!(parse_exchange(Reader(&duplicate), vec![1]).is_none());
        }
        for method in ["GET", "HEAD"] {
            let bytes = packet(url, method, &[("Authorization", "Basic abc")]);
            assert!(parse_exchange(Reader(&bytes), Vec::new()).is_some());
            assert!(parse_exchange(Reader(&bytes), vec![1]).is_none());
        }
        assert!(parse_exchange(Reader(&packet(url, "PUT", &[])), vec![0; MAX_BODY + 1]).is_none());
    }

    #[test]
    fn identity_and_conditional_ranges_preserve_the_request_headers() {
        let _guard = generation_guard();
        let headers = [
            ("If-Range", "\"v1\""),
            ("Accept-Encoding", "Identity"),
            ("Range", "bytes=42-"),
        ];
        for method in ["GET", "HEAD"] {
            let packet = read_packet(
                "https://example.org/",
                method,
                &headers,
                current_generation(),
            );
            let read = parse(Reader(&packet)).unwrap();
            for (name, value) in headers {
                assert_eq!(read.headers[name], value);
            }
        }
    }

    #[test]
    fn rejects_ambiguous_ranges_and_explicit_compression() {
        let _guard = generation_guard();
        let range = ("Range", "bytes=42-");
        let validator = ("If-Range", "\"v1\"");
        let identity = ("Accept-Encoding", "identity");
        let cases: &[&[(&str, &str)]] = &[
            &[validator],
            &[range, ("RANGE", "bytes=0-")],
            &[range, validator, ("if-range", "\"v2\"")],
            &[identity, ("accept-encoding", "identity")],
            &[("Accept-Encoding", "gzip")],
            &[("Accept-Encoding", "identity, br")],
            &[range, identity, ("CoOkIe", "s=1")],
            &[range, identity, ("Authorization", "fixture")],
            &[("Content-Length", "0")],
            &[("Transfer-Encoding", "chunked")],
        ];
        for headers in cases {
            let packet = read_packet("https://example.org/", "GET", headers, current_generation());
            assert!(parse(Reader(&packet)).is_none(), "{headers:?}");
        }
    }

    #[test]
    fn v1_never_accepts_a_write_or_trailing_body() {
        let _guard = generation_guard();
        for method in ["POST", "GET", "HEAD"] {
            let mut packet = request("https://example.org/", method, "Accept");
            put_text(&mut packet, "body");
            assert!(parse(Reader(&packet)).is_none());
        }
    }

    #[test]
    fn rejects_unsafe_requests_before_network_access() {
        let _guard = generation_guard();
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
            "Host",
        ] {
            assert!(parse(Reader(&request(url, "GET", header))).is_none());
        }
        // Range is permitted for anonymous IMAGE/MEDIA streaming (host guards block it on PAGE/API/PROBE).
        assert!(parse(Reader(&request(url, "GET", "Range"))).is_some());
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
        let _guard = generation_guard();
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
        let _guard = generation_guard();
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

    fn stream_read(server: std::net::SocketAddr, limit: usize, follow: bool) -> Read {
        Read {
            method: Method::GET,
            url: Url::parse(&format!("http://{server}/")).unwrap(),
            headers: HeaderMap::new(),
            body: Vec::new(),
            route: Route {
                host: "example.org".to_owned(),
                proxy: None,
                addresses: vec![server],
                connect_ms: 1000,
                generation: current_generation(),
            },
            read_ms: 1500,
            limit,
            follow,
            retry: false,
            total_ms: 0,
        }
    }

    fn plain_client() -> Client {
        Client::builder()
            .no_proxy()
            .redirect(reqwest::redirect::Policy::none())
            .build()
            .unwrap()
    }

    fn read_head(socket: &mut std::net::TcpStream) -> Vec<u8> {
        let mut head = Vec::new();
        let mut byte = [0u8; 1];
        while !head.ends_with(b"\r\n\r\n") {
            match socket.read(&mut byte) {
                Ok(0) | Err(_) => break,
                Ok(_) => head.push(byte[0]),
            }
        }
        head
    }

    fn check_cookie_free_reuse(method: Method) {
        let server = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let address = server.local_addr().unwrap();
        let remote = std::thread::spawn(move || {
            let (mut socket, _) = server.accept().unwrap();
            socket
                .set_read_timeout(Some(Duration::from_secs(3)))
                .unwrap();
            assert!(read_head(&mut socket).starts_with(b"GET / "));
            socket
                .write_all(b"HTTP/1.1 200 OK\r\nSet-Cookie: sid=fixture; Path=/\r\nContent-Length: 2\r\n\r\nok")
                .unwrap();
            let next = read_head(&mut socket);
            socket
                .write_all(b"HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n")
                .unwrap();
            String::from_utf8(next).unwrap()
        });
        let first = stream_read(address, 16, false);
        // Use the production builder with cleartext loopback so the server can inspect both heads.
        let client = route_builder(&first.route, &[]).unwrap().build().unwrap();
        let mut second = stream_read(address, 16, false);
        second.method = method.clone();
        runtime().unwrap().block_on(async {
            assert_eq!(exchange(client.clone(), first).await.unwrap().body, b"ok");
            assert_eq!(exchange(client, second).await.unwrap().code, 200);
        });
        let head = remote.join().unwrap();
        assert!(head.starts_with(&format!("{method} / ")));
        assert!(head.ends_with("\r\n\r\n"));
        assert!(!head.to_ascii_lowercase().contains("\r\ncookie:"));
    }

    #[test]
    fn pooled_get_does_not_replay_set_cookie() {
        check_cookie_free_reuse(Method::GET);
    }

    #[test]
    fn pooled_head_does_not_replay_set_cookie() {
        check_cookie_free_reuse(Method::HEAD);
    }

    #[test]
    fn a_stream_delivers_the_first_block_before_the_server_finishes() {
        let _guard = generation_guard();
        let server = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let address = server.local_addr().unwrap();
        let (release_tx, release_rx) = std::sync::mpsc::channel::<()>();
        let worker = std::thread::spawn(move || {
            let (mut socket, _) = server.accept().unwrap();
            read_head(&mut socket);
            socket
                .write_all(b"HTTP/1.1 200 OK\r\nContent-Length: 12\r\n\r\nfirst-")
                .unwrap();
            socket.flush().unwrap();
            release_rx.recv_timeout(Duration::from_secs(5)).unwrap();
            socket.write_all(b"second").unwrap();
            socket.flush().unwrap();
        });
        let read = stream_read(address, 1024, false);
        let id = spawn_stream(runtime().unwrap(), read, &[], Some(plain_client()));
        let head = next_event(id, 2_000).unwrap();
        assert!(matches!(head, Event::Head { code: 200, .. }));
        let first = next_event(id, 2_000).unwrap();
        assert!(matches!(&first, Event::Chunk(bytes) if bytes == b"first-"));
        release_tx.send(()).unwrap();
        let mut body = Vec::new();
        loop {
            match next_event(id, 2_000).unwrap() {
                Event::Chunk(bytes) => body.extend_from_slice(&bytes),
                Event::Done => break,
                other => panic!("unexpected event: {other:?}"),
            }
        }
        assert_eq!(b"second", &body[..]);
        worker.join().unwrap();
    }

    #[test]
    fn large_reads_are_delivered_in_bounded_blocks() {
        let chunk = vec![9u8; DELIVERY_BLOCK * 2 + 5];
        let sizes = blocks(&chunk).map(<[u8]>::len).collect::<Vec<_>>();
        assert_eq!(vec![DELIVERY_BLOCK, DELIVERY_BLOCK, 5], sizes);
    }

    #[test]
    fn range_header_is_accepted_and_limit_zero_streams_unbounded() {
        let _guard = generation_guard();
        let mut packet = Vec::new();
        put_text(&mut packet, "https://example.org/video.mp4");
        put_text(&mut packet, "GET");
        crate::put_int(&mut packet, 1000);
        crate::put_int(&mut packet, 1500);
        crate::put_int(&mut packet, 0); // unbounded streaming
        crate::put_int(&mut packet, 1);
        crate::put_int(&mut packet, 0);
        packet.extend(current_generation().to_be_bytes());
        put_text(&mut packet, "");
        crate::put_int(&mut packet, 1);
        put_text(&mut packet, "127.0.0.1");
        crate::put_int(&mut packet, 1);
        put_text(&mut packet, "Range");
        put_text(&mut packet, "bytes=0-11");
        crate::put_int(&mut packet, 0);
        let parsed = parse(Reader(&packet)).expect("range + limit=0 must parse");
        assert_eq!(parsed.limit, 0);
        assert_eq!(
            parsed
                .headers
                .get("range")
                .and_then(|value| value.to_str().ok()),
            Some("bytes=0-11")
        );

        let server = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let address = server.local_addr().unwrap();
        let worker = std::thread::spawn(move || {
            let (mut socket, _) = server.accept().unwrap();
            read_head(&mut socket);
            let _ = socket.write_all(
                b"HTTP/1.1 206 Partial Content\r\nContent-Range: bytes 0-11/24\r\nContent-Length: 12\r\n\r\npartial-data",
            );
            let _ = socket.flush();
        });
        let read = stream_read(address, 0, false);
        let id = spawn_stream(runtime().unwrap(), read, &[], Some(plain_client()));
        assert!(matches!(
            next_event(id, 2_000).unwrap(),
            Event::Head { code: 206, .. }
        ));
        let mut body = Vec::new();
        loop {
            match next_event(id, 2_000).unwrap() {
                Event::Chunk(bytes) => body.extend_from_slice(&bytes),
                Event::Done => break,
                other => panic!("unexpected event: {other:?}"),
            }
        }
        assert_eq!(b"partial-data", &body[..]);
        worker.join().unwrap();
    }

    #[test]
    fn a_stream_stops_at_its_limit_before_the_head_or_mid_body() {
        let _guard = generation_guard();
        let server = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let address = server.local_addr().unwrap();
        let worker = std::thread::spawn(move || {
            let (mut socket, _) = server.accept().unwrap();
            read_head(&mut socket);
            let _ = socket.write_all(b"HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\n");
            let _ = socket.write_all(&[1u8; 32]);
        });
        let read = stream_read(address, 8, false);
        let id = spawn_stream(runtime().unwrap(), read, &[], Some(plain_client()));
        assert!(matches!(
            next_event(id, 2_000).unwrap(),
            Event::Failed(Failure::Limit)
        ));
        worker.join().unwrap();

        let server = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let address = server.local_addr().unwrap();
        let worker = std::thread::spawn(move || {
            let (mut socket, _) = server.accept().unwrap();
            read_head(&mut socket);
            let _ = socket.write_all(b"HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n");
            let chunk = vec![3u8; 24 * 1024];
            let size = format!("{:x}\r\n", chunk.len());
            for _ in 0..16 {
                if socket.write_all(size.as_bytes()).is_err()
                    || socket.write_all(&chunk).is_err()
                    || socket.write_all(b"\r\n").is_err()
                {
                    break;
                }
            }
            let _ = socket.write_all(b"0\r\n\r\n");
        });
        let read = stream_read(address, 64 * 1024, false);
        let id = spawn_stream(runtime().unwrap(), read, &[], Some(plain_client()));
        assert!(matches!(
            next_event(id, 2_000).unwrap(),
            Event::Head { code: 200, .. }
        ));
        let mut total = 0usize;
        loop {
            match next_event(id, 2_000).unwrap() {
                Event::Chunk(bytes) => {
                    assert!(bytes.len() <= DELIVERY_BLOCK);
                    total += bytes.len();
                }
                Event::Failed(Failure::Limit) => break,
                other => panic!("unexpected event: {other:?}"),
            }
        }
        assert!(total <= 64 * 1024);
        worker.join().unwrap();
    }

    #[test]
    fn closing_a_stream_aborts_a_stalled_read() {
        let _guard = generation_guard();
        let server = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let address = server.local_addr().unwrap();
        let (release_tx, release_rx) = std::sync::mpsc::channel::<()>();
        let worker = std::thread::spawn(move || {
            let (mut socket, _) = server.accept().unwrap();
            read_head(&mut socket);
            socket
                .write_all(b"HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\nfirst")
                .unwrap();
            socket.flush().unwrap();
            let _ = release_rx.recv_timeout(Duration::from_secs(5));
            let _ = socket.write_all(b"-rest");
        });
        let read = stream_read(address, 1024, false);
        let id = spawn_stream(runtime().unwrap(), read, &[], Some(plain_client()));
        assert!(matches!(
            next_event(id, 2_000).unwrap(),
            Event::Head { code: 200, .. }
        ));
        assert!(matches!(
            next_event(id, 2_000).unwrap(),
            Event::Chunk(bytes) if bytes == b"first"
        ));
        let started = std::time::Instant::now();
        close_stream(id);
        assert!(next_event(id, 100).is_none());
        assert!(started.elapsed() < Duration::from_secs(1));
        close_stream(id);
        release_tx.send(()).unwrap();
        worker.join().unwrap();
    }

    #[test]
    fn a_stream_stops_at_its_total_time_budget() {
        let _guard = generation_guard();
        let server = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let address = server.local_addr().unwrap();
        let (release_tx, release_rx) = std::sync::mpsc::channel::<()>();
        let worker = std::thread::spawn(move || {
            let (mut socket, _) = server.accept().unwrap();
            read_head(&mut socket);
            socket
                .write_all(b"HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\nfirst")
                .unwrap();
            socket.flush().unwrap();
            let _ = release_rx.recv_timeout(Duration::from_secs(5));
        });
        let mut read = stream_read(address, 1024, false);
        read.read_ms = 5_000;
        read.total_ms = 500;
        let started = std::time::Instant::now();
        let id = spawn_stream(runtime().unwrap(), read, &[], Some(plain_client()));
        assert!(matches!(
            next_event(id, 2_000).unwrap(),
            Event::Head { code: 200, .. }
        ));
        loop {
            match next_event(id, 2_000).unwrap() {
                Event::Chunk(bytes) => assert_eq!(b"first", &bytes[..]),
                Event::Failed(Failure::Cancelled) => break,
                other => panic!("unexpected event: {other:?}"),
            }
        }
        assert!(started.elapsed() < Duration::from_secs(3));
        release_tx.send(()).unwrap();
        worker.join().unwrap();
    }

    #[test]
    fn closing_a_stream_terminates_its_background_task() {
        let _guard = generation_guard();
        let server = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let address = server.local_addr().unwrap();
        let (release_tx, release_rx) = std::sync::mpsc::channel::<()>();
        let worker = std::thread::spawn(move || {
            let (mut socket, _) = server.accept().unwrap();
            read_head(&mut socket);
            socket
                .write_all(b"HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\nfirst")
                .unwrap();
            socket.flush().unwrap();
            let _ = release_rx.recv_timeout(Duration::from_secs(5));
        });
        let read = stream_read(address, 1024, false);
        let id = spawn_stream(runtime().unwrap(), read, &[], Some(plain_client()));
        assert!(matches!(
            next_event(id, 2_000).unwrap(),
            Event::Head { code: 200, .. }
        ));
        let handle = stream_handle(id).unwrap();
        close_stream(id);
        let deadline = std::time::Instant::now() + Duration::from_secs(3);
        while !handle.task.is_finished() && std::time::Instant::now() < deadline {
            std::thread::yield_now();
        }
        assert!(
            handle.task.is_finished(),
            "the background read must stop when the host closes the stream"
        );
        release_tx.send(()).unwrap();
        worker.join().unwrap();
    }

    #[test]
    fn a_paused_consumer_does_not_block_the_native_read_past_its_budget() {
        let _guard = generation_guard();
        let server = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let address = server.local_addr().unwrap();
        let worker = std::thread::spawn(move || {
            let (mut socket, _) = server.accept().unwrap();
            read_head(&mut socket);
            let _ = socket.write_all(b"HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n");
            let chunk = vec![5u8; 64 * 1024];
            let size = format!("{:x}\r\n", chunk.len());
            for _ in 0..64 {
                if socket.write_all(size.as_bytes()).is_err()
                    || socket.write_all(&chunk).is_err()
                    || socket.write_all(b"\r\n").is_err()
                {
                    break;
                }
            }
            let _ = socket.write_all(b"0\r\n\r\n");
        });
        let mut read = stream_read(address, 4 << 20, false);
        read.read_ms = 5_000;
        read.total_ms = 500;
        let id = spawn_stream(runtime().unwrap(), read, &[], Some(plain_client()));
        assert!(matches!(
            next_event(id, 2_000).unwrap(),
            Event::Head { code: 200, .. }
        ));
        let handle = stream_handle(id).unwrap();
        // The consumer stops here: the queue fills up and the producer waits for room.
        let deadline = std::time::Instant::now() + Duration::from_secs(3);
        while !handle.task.is_finished() && std::time::Instant::now() < deadline {
            std::thread::yield_now();
        }
        assert!(
            handle.task.is_finished(),
            "a paused consumer must not keep the native read past its budget"
        );
        let mut failure = None;
        while let Some(event) = next_event(id, 1_000) {
            match event {
                Event::Chunk(_) => continue,
                Event::Failed(error) => {
                    failure = Some(error);
                    break;
                }
                other => panic!("unexpected event: {other:?}"),
            }
        }
        assert_eq!(failure, Some(Failure::Cancelled));
        worker.join().unwrap();
    }

    #[test]
    fn a_redirect_head_is_delivered_without_a_body_stream() {
        let _guard = generation_guard();
        let server = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let address = server.local_addr().unwrap();
        let worker = std::thread::spawn(move || {
            let (mut socket, _) = server.accept().unwrap();
            read_head(&mut socket);
            socket
                .write_all(b"HTTP/1.1 302 Found\r\nLocation: /next\r\nContent-Length: 5\r\n\r\n")
                .unwrap();
        });
        let read = stream_read(address, 1024, true);
        let id = spawn_stream(runtime().unwrap(), read, &[], Some(plain_client()));
        assert!(matches!(
            next_event(id, 2_000).unwrap(),
            Event::Head { code: 302, .. }
        ));
        assert!(matches!(next_event(id, 2_000).unwrap(), Event::Done));
        worker.join().unwrap();
    }

    #[test]
    fn a_truncated_stream_reports_a_network_failure_after_delivered_blocks() {
        let _guard = generation_guard();
        let server = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let address = server.local_addr().unwrap();
        let worker = std::thread::spawn(move || {
            let (mut socket, _) = server.accept().unwrap();
            read_head(&mut socket);
            socket
                .write_all(b"HTTP/1.1 200 OK\r\nContent-Length: 10\r\n\r\nfour")
                .unwrap();
        });
        let read = stream_read(address, 1024, false);
        let id = spawn_stream(runtime().unwrap(), read, &[], Some(plain_client()));
        assert!(matches!(
            next_event(id, 2_000).unwrap(),
            Event::Head { code: 200, .. }
        ));
        let mut body = Vec::new();
        loop {
            match next_event(id, 2_000).unwrap() {
                Event::Chunk(bytes) => body.extend_from_slice(&bytes),
                Event::Failed(Failure::Network) => break,
                other => panic!("unexpected event: {other:?}"),
            }
        }
        assert_eq!(b"four", &body[..]);
        worker.join().unwrap();
    }

    #[test]
    fn stream_events_encode_their_kind_and_failure_category() {
        assert_eq!(vec![0u8], encode_event(&Event::Pending));
        assert_eq!(vec![3u8], encode_event(&Event::Done));
        assert_eq!(
            vec![1u8, 0, 0, 0, 204, 1, 7],
            encode_event(&Event::Head {
                code: 204,
                h2: true,
                headers: vec![7],
            })
        );
        assert_eq!(vec![2u8, 9, 8], encode_event(&Event::Chunk(vec![9, 8])));
        assert_eq!(vec![4u8, 2], encode_event(&Event::Failed(Failure::Limit)));
        assert_eq!(vec![4u8, 4], encode_event(&Event::Failed(Failure::Tls)));
    }

    #[test]
    fn a_route_from_an_older_generation_is_rejected() {
        let _guard = generation_guard();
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
        let _guard = generation_guard();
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
        let _guard = generation_guard();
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
        let _guard = generation_guard();
        let raw: &'static [u8] = b"HTTP/1.1 200 OK\r\nContent-Encoding: gzip\r\nContent-Length: 31\r\n\r\n\x1f\x8b\x08\x00\x00\x00\x00\x00\x00\x0a\xcb\x48\xcd\xc9\xc9\xd7\x2d\xcf\x2f\xca\x49\x01\x00\x5b\x02\xd4\xb1\x0b\x00\x00\x00";
        let response = local_with_limit(raw, 1024).unwrap();
        assert_eq!(response.body, b"hello-world");
    }

    #[test]
    fn eviction_drops_clients_from_older_network_generations_and_rebuilds_them() {
        let _guard = generation_guard();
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
