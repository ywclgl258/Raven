use std::collections::HashMap;
use std::convert::Infallible;
use std::net::{Ipv4Addr, SocketAddr};
use std::pin::Pin;
use std::sync::{Arc, Mutex};

use bytes::Bytes;
use futures_util::StreamExt;
use http::header::{
    HeaderMap, HeaderName, HeaderValue, ACCEPT_RANGES, ALLOW, CONTENT_LENGTH, CONTENT_RANGE,
    CONTENT_TYPE, RANGE,
};
use http::{Method, Request, Response, StatusCode};
use http_body_util::combinators::BoxBody;
use http_body_util::{BodyExt, Empty, Full, StreamBody};
use hyper::body::{Frame, Incoming};
use hyper::server::conn::http1;
use hyper::service::service_fn;
use hyper_util::rt::TokioIo;
use raven_net::{
    execute_with_redirect_policy, sanitize_headers_for_profile, ClientProfile, RavenHttpPool,
    DEFAULT_MAX_REDIRECTS,
};
use tokio::net::TcpListener;
use tokio::sync::watch;
use url::Url;

use crate::auth::ProxyToken;
use crate::cache::{is_vod_hls_playlist, CacheTier, CacheWriteOptions, MediaCacheManager};
use crate::error::ProxyError;
use crate::hls;
use crate::refresh::{should_refresh_on_status, RefreshCoordinator, StreamUrlRefresher};
use crate::unwrap::{
    check_buffer_limit, parse_single_byte_range, slice_byte_range, MediaTransportUnwrapper,
};

type ProxyBody = BoxBody<Bytes, std::io::Error>;
type UpstreamBody = Pin<Box<dyn futures_util::Stream<Item = reqwest::Result<Bytes>> + Send + Sync>>;

/// Stream descriptor registered with [`LocalMediaProxyServer`].
#[derive(Clone)]
pub struct StreamRegistration {
    pub stream_id: String,
    pub target_url: String,
    pub headers: Vec<(String, String)>,
    pub content_type: Option<String>,
    pub cache_tier: CacheTier,
    pub session_key: Option<String>,
    pub hls_session_prefix: Option<String>,
    pub allow_upstream: bool,
    pub incognito: bool,
    pub stream_cache_enabled: bool,
    pub seek_cache_enabled: bool,
    pub unwrapper: Option<Arc<dyn MediaTransportUnwrapper>>,
    pub refresher: Option<Arc<dyn StreamUrlRefresher>>,
}

impl StreamRegistration {
    /// Creates a minimal online stream registration with caching disabled by default.
    pub fn new(stream_id: impl Into<String>, target_url: impl Into<String>) -> Self {
        Self {
            stream_id: stream_id.into(),
            target_url: target_url.into(),
            headers: Vec::new(),
            content_type: None,
            cache_tier: CacheTier::OptionalStream,
            session_key: None,
            hls_session_prefix: None,
            allow_upstream: true,
            incognito: false,
            stream_cache_enabled: false,
            seek_cache_enabled: false,
            unwrapper: None,
            refresher: None,
        }
    }
}

#[derive(Clone)]
struct RegisteredStream {
    reg: StreamRegistration,
    routes: Arc<hls::Routes>,
}

impl RegisteredStream {
    fn child(mut self, key: &str) -> Option<Self> {
        let target = self.routes.lookup(key)?;
        let reg = &mut self.reg;
        reg.stream_id = format!("hls|{}|{key}", reg.stream_id);
        reg.target_url = target.url.into();
        reg.content_type = (target.kind == hls::Kind::Playlist).then(|| hls::MIME.to_owned());
        // A failed child must never be replaced by a refreshed *parent* manifest.
        reg.refresher = None;
        if target.kind == hls::Kind::Key {
            reg.incognito = true;
            reg.unwrapper = None;
        }
        reg.headers = reg
            .headers
            .iter()
            .filter_map(|(name, value)| {
                let value = match name.to_ascii_lowercase().as_str() {
                    "user-agent" | "accept" | "accept-language" => value.clone(),
                    "referer" | "origin" => {
                        let page = Url::parse(value).ok()?;
                        if !matches!(page.scheme(), "http" | "https") {
                            return None;
                        }
                        let origin = page.origin().ascii_serialization();
                        if name.eq_ignore_ascii_case("referer") {
                            format!("{origin}/")
                        } else {
                            origin
                        }
                    }
                    _ => return None,
                };
                Some((name.clone(), value))
            })
            .collect();
        Some(self)
    }
}

struct ServerState {
    port: u16,
    token: ProxyToken,
    pool: RavenHttpPool,
    cache: Arc<MediaCacheManager>,
    streams: Mutex<HashMap<String, RegisteredStream>>,
    refresh_coordinator: RefreshCoordinator,
}

impl ServerState {
    fn lookup(&self, path: &str) -> Option<RegisteredStream> {
        if let Some(path) = path.strip_prefix("/hls/") {
            let (scope, key) = path.split_once('/')?;
            let parent = self
                .lock_streams()
                .values()
                .find(|v| v.routes.scope == scope)
                .cloned()?;
            return parent.child(key);
        }
        self.lock_streams().get(&extract_stream_id(path)?).cloned()
    }

    fn lock_streams(&self) -> std::sync::MutexGuard<'_, HashMap<String, RegisteredStream>> {
        match self.streams.lock() {
            Ok(g) => g,
            Err(p) => p.into_inner(),
        }
    }
}

/// Authenticated `127.0.0.1` loopback HTTP proxy for Media3 / `libmpv` playback.
pub struct LocalMediaProxyServer {
    port: u16,
    state: Arc<ServerState>,
    shutdown_tx: watch::Sender<bool>,
}

impl LocalMediaProxyServer {
    /// Starts the proxy on an ephemeral `127.0.0.1:0` loopback port with a fresh pool, cache,
    /// and 256-bit random authentication token.
    pub async fn start() -> Result<Self, ProxyError> {
        Self::start_with_pool(RavenHttpPool::new()?).await
    }

    /// Reuse the engine's clients and live proxy settings while keeping each
    /// playback server's authentication token, stream registry and cache private.
    pub async fn start_with_pool(pool: RavenHttpPool) -> Result<Self, ProxyError> {
        let cache = Arc::new(MediaCacheManager::new());
        let token = ProxyToken::generate();
        Self::start_with(pool, cache, token).await
    }

    /// Starts the proxy on `127.0.0.1:0` using caller-supplied shared pool, cache, and token.
    pub async fn start_with(
        pool: RavenHttpPool,
        cache: Arc<MediaCacheManager>,
        token: ProxyToken,
    ) -> Result<Self, ProxyError> {
        let bind_addr = SocketAddr::from((Ipv4Addr::LOCALHOST, 0));
        let listener = TcpListener::bind(bind_addr).await?;
        let local_addr = listener.local_addr()?;
        let (shutdown_tx, mut shutdown_rx) = watch::channel(false);

        let state = Arc::new(ServerState {
            port: local_addr.port(),
            token,
            pool,
            cache,
            streams: Mutex::new(HashMap::new()),
            refresh_coordinator: RefreshCoordinator::new(),
        });

        let task_state = Arc::clone(&state);
        tokio::spawn(async move {
            loop {
                tokio::select! {
                    changed = shutdown_rx.changed() => {
                        if changed.is_err() || *shutdown_rx.borrow() {
                            break;
                        }
                    }
                    accepted = listener.accept() => {
                        let Ok((stream, _peer)) = accepted else {
                            continue;
                        };
                        let conn_state = Arc::clone(&task_state);
                        tokio::spawn(async move {
                            let io = TokioIo::new(stream);
                            let service = service_fn(move |req: Request<Incoming>| {
                                let req_state = Arc::clone(&conn_state);
                                async move {
                                    Ok::<_, Infallible>(handle_request(req_state, req).await)
                                }
                            });
                            let _ = http1::Builder::new()
                                .serve_connection(io, service)
                                .await;
                        });
                    }
                }
            }
        });

        Ok(Self {
            port: local_addr.port(),
            state,
            shutdown_tx,
        })
    }

    /// Returns the ephemeral loopback TCP port bound by this server.
    pub fn port(&self) -> u16 {
        self.port
    }

    /// Returns the server's ephemeral 256-bit authentication token.
    pub fn token(&self) -> &ProxyToken {
        &self.state.token
    }

    /// Returns a handle to the underlying 4-tier [`MediaCacheManager`].
    pub fn cache(&self) -> &Arc<MediaCacheManager> {
        &self.state.cache
    }

    /// Builds the authenticated loopback playback URL for `stream_id`.
    pub fn proxy_url(&self, stream_id: &str) -> String {
        format!(
            "http://127.0.0.1:{}/stream/{}?token={}",
            self.port,
            encode_path_segment(stream_id),
            self.state.token.as_str()
        )
    }

    /// Registers (or replaces) a stream entry and returns its authenticated loopback proxy URL.
    pub fn register_stream(&self, reg: StreamRegistration) -> String {
        let id = reg.stream_id.clone();
        self.state.lock_streams().insert(
            id.clone(),
            RegisteredStream {
                reg,
                routes: Arc::new(hls::Routes::new()),
            },
        );
        self.proxy_url(&id)
    }

    /// Removes a previously registered stream entry.
    pub fn unregister_stream(&self, stream_id: &str) {
        self.state.lock_streams().remove(stream_id);
    }

    /// Signals the loopback accept loop to stop accepting new connections.
    pub fn shutdown(&self) {
        let _ = self.shutdown_tx.send(true);
    }
}

impl Drop for LocalMediaProxyServer {
    fn drop(&mut self) {
        self.shutdown();
    }
}

async fn handle_request(state: Arc<ServerState>, req: Request<Incoming>) -> Response<ProxyBody> {
    if let Err(err) = state.token.verify_request(&req) {
        return text_response(StatusCode::FORBIDDEN, &err.to_string());
    }

    let method = req.method().clone();
    if method != Method::GET && method != Method::HEAD {
        let mut resp = text_response(StatusCode::METHOD_NOT_ALLOWED, "Method Not Allowed");
        resp.headers_mut()
            .insert(ALLOW, HeaderValue::from_static("GET, HEAD"));
        return resp;
    }

    let Some(RegisteredStream { reg, routes }) = state.lookup(req.uri().path()) else {
        return text_response(StatusCode::NOT_FOUND, "Stream not registered");
    };

    let is_head = method == Method::HEAD;
    let client_range = req
        .headers()
        .get(RANGE)
        .and_then(|v| v.to_str().ok())
        .map(str::to_owned);

    let cache_key = cache_key_for_registration(&reg);
    if let Some(hit) = state
        .cache
        .get(reg.cache_tier, &cache_key, reg.session_key.as_deref())
    {
        let content_type = hit.content_type.or_else(|| reg.content_type.clone());
        if hls::is_playlist(&reg.target_url, content_type.as_deref()) || hls::has_header(&hit.data)
        {
            let Ok(base) = Url::parse(&reg.target_url) else {
                return text_response(StatusCode::BAD_GATEWAY, "Invalid HLS base URL");
            };
            return playlist_response(
                &state,
                &reg,
                &routes,
                &base,
                hit.data,
                None,
                client_range.as_deref(),
                is_head,
            );
        }
        return build_bytes_response(
            hit.data,
            content_type.as_deref(),
            client_range.as_deref(),
            is_head,
        );
    }

    // Strict offline isolation: never contact upstream when allow_upstream is false.
    if !reg.allow_upstream {
        return text_response(StatusCode::NOT_FOUND, "Offline media not found in cache");
    }

    fetch_upstream_and_respond(state, reg, routes, cache_key, method, client_range, is_head).await
}

async fn fetch_upstream_and_respond(
    state: Arc<ServerState>,
    reg: StreamRegistration,
    routes: Arc<hls::Routes>,
    cache_key: String,
    method: Method,
    client_range: Option<String>,
    is_head: bool,
) -> Response<ProxyBody> {
    let mut current_url = reg.target_url.clone();
    let mut current_headers = reg.headers.clone();
    let mut refreshed_once = false;

    let response = loop {
        let parsed_url = match Url::parse(&current_url) {
            Ok(url) if matches!(url.scheme(), "http" | "https") => url,
            Ok(_) => {
                return text_response(StatusCode::BAD_GATEWAY, "Disallowed upstream URL scheme");
            }
            Err(err) => {
                return text_response(
                    StatusCode::BAD_GATEWAY,
                    &format!("Invalid upstream URL: {err}"),
                );
            }
        };

        let mut upstream_headers =
            build_upstream_headers(&current_headers, client_range.as_deref());

        if hls::is_playlist(&current_url, reg.content_type.as_deref()) || reg.unwrapper.is_some() {
            upstream_headers.remove(RANGE);
        }
        let upstream_resp = match execute_with_redirect_policy(
            &state.pool,
            ClientProfile::Media,
            method.clone(),
            &parsed_url,
            upstream_headers,
            None,
            DEFAULT_MAX_REDIRECTS,
            |target| hls::allowed(&parsed_url, target),
        )
        .await
        {
            Ok(resp) => resp,
            Err(_) => {
                return text_response(StatusCode::BAD_GATEWAY, "Upstream request failed");
            }
        };

        let status = upstream_resp.status().as_u16();
        if should_refresh_on_status(status) && !refreshed_once {
            if let Some(refresher) = reg.refresher.clone() {
                drop(upstream_resp);
                match state
                    .refresh_coordinator
                    .refresh_once(&reg.stream_id, &current_url, status, refresher.as_ref())
                    .await
                {
                    Ok(fresh) => {
                        if !Url::parse(&fresh.url).is_ok_and(|url| hls::allowed(&parsed_url, &url))
                        {
                            return text_response(
                                StatusCode::BAD_GATEWAY,
                                "Invalid refreshed media URL",
                            );
                        }
                        {
                            let mut guard = state.lock_streams();
                            if let Some(existing) = guard.get_mut(&reg.stream_id) {
                                if Arc::ptr_eq(&existing.routes, &routes)
                                    && existing.reg.target_url == current_url
                                {
                                    existing.reg.target_url = fresh.url.clone();
                                    existing.reg.headers = fresh.headers.clone();
                                }
                            }
                        }
                        current_url = fresh.url;
                        current_headers = fresh.headers;
                        refreshed_once = true;
                        continue;
                    }
                    Err(err) => {
                        return text_response(
                            StatusCode::BAD_GATEWAY,
                            &format!("Stream refresh failed: {err}"),
                        );
                    }
                }
            }
        }

        break upstream_resp;
    };

    let status = response.status();
    let upstream_ct = response
        .headers()
        .get(CONTENT_TYPE)
        .and_then(|v| v.to_str().ok())
        .map(str::to_owned);
    let content_length = response
        .headers()
        .get(CONTENT_LENGTH)
        .and_then(|v| v.to_str().ok())
        .and_then(|s| s.parse::<u64>().ok())
        .or_else(|| {
            if is_head {
                None
            } else {
                response.content_length()
            }
        });
    let content_range = response.headers().get(CONTENT_RANGE).cloned();
    let accept_ranges = response.headers().get(ACCEPT_RANGES).cloned();
    let base = response.url().clone();
    let playlist_hint = hls::is_playlist(&current_url, reg.content_type.as_deref())
        || hls::is_playlist(base.as_str(), upstream_ct.as_deref());
    let effective_ct = reg.content_type.clone().or(upstream_ct);

    if is_head || !status.is_success() {
        return build_passthrough_response(
            status,
            effective_ct.as_deref(),
            content_length,
            content_range,
            accept_ranges,
            is_head,
            Box::pin(response.bytes_stream()),
        );
    }

    let can_cache = status == StatusCode::OK
        && reg.cache_tier != CacheTier::PermanentOffline
        && state.cache.can_write(
            reg.cache_tier,
            reg.incognito,
            reg.stream_cache_enabled,
            reg.seek_cache_enabled,
        );

    // Some CDNs use an opaque URL and application/octet-stream for every resource.
    // Probe only the magic bytes and replay all consumed chunks for ordinary media.
    let mut stream: UpstreamBody = Box::pin(response.bytes_stream());
    let mut probe = Vec::new();
    if !playlist_hint || reg.unwrapper.is_some() {
        let mut prefix = Vec::new();
        while probe.len() < 10 {
            match stream.next().await {
                Some(Ok(chunk)) => {
                    if chunk.is_empty() {
                        continue;
                    }
                    probe.extend(chunk.iter().take(10 - probe.len()));
                    prefix.push(Ok(chunk));
                    if !matches!(probe.first(), Some(0xef | b'#') | None) {
                        break;
                    }
                }
                Some(Err(_)) => {
                    return text_response(StatusCode::BAD_GATEWAY, "Upstream read error")
                }
                None => break,
            }
        }
        stream = Box::pin(futures_util::stream::iter(prefix).chain(stream));
    }
    if (playlist_hint || hls::has_header(&probe)) && status != StatusCode::OK {
        return text_response(StatusCode::BAD_GATEWAY, "Incomplete HLS manifest");
    }
    if hls::has_header(&probe) || (playlist_hint && reg.unwrapper.is_none()) {
        return handle_hls_playlist_response(
            state,
            reg,
            routes,
            base,
            stream,
            content_length,
            client_range,
            can_cache.then_some(cache_key),
        )
        .await;
    }
    if let Some(unwrapper) = reg.unwrapper.clone() {
        return handle_unwrapped_response(
            state,
            reg,
            routes,
            base,
            cache_key,
            unwrapper,
            stream,
            effective_ct,
            content_length,
            client_range,
            playlist_hint,
        )
        .await;
    }

    if reg.cache_tier == CacheTier::HlsVodSeek && status == StatusCode::OK {
        if can_cache {
            let max_seg = state.cache.hls_segment_max_bytes();
            let is_vod = reg
                .hls_session_prefix
                .as_deref()
                .and_then(|p| state.cache.is_hls_session_vod(p))
                == Some(true);
            if is_vod && content_length.map(|l| l <= max_seg as u64).unwrap_or(true) {
                return handle_bounded_cached_response(
                    state,
                    reg,
                    cache_key,
                    stream,
                    effective_ct,
                    client_range,
                    max_seg,
                )
                .await;
            }
        }
    } else if can_cache {
        if let Some(tier_max) = state.cache.tier_max_bytes(reg.cache_tier) {
            if content_length.map(|l| l <= tier_max as u64).unwrap_or(true) {
                return handle_bounded_cached_response(
                    state,
                    reg,
                    cache_key,
                    stream,
                    effective_ct,
                    client_range,
                    tier_max,
                )
                .await;
            }
        }
    }

    build_passthrough_response(
        status,
        effective_ct.as_deref(),
        content_length,
        content_range,
        accept_ranges,
        false,
        stream,
    )
}

#[allow(clippy::too_many_arguments)]
async fn handle_unwrapped_response(
    state: Arc<ServerState>,
    reg: StreamRegistration,
    routes: Arc<hls::Routes>,
    base: Url,
    cache_key: String,
    unwrapper: Arc<dyn MediaTransportUnwrapper>,
    mut stream: UpstreamBody,
    fallback_ct: Option<String>,
    content_length: Option<u64>,
    client_range: Option<String>,
    playlist_hint: bool,
) -> Response<ProxyBody> {
    let max_bytes = unwrapper.max_buffered_bytes();
    let probe_target = unwrapper.probe_bytes().min(max_bytes);
    let mut prefix = Vec::with_capacity(probe_target);

    while prefix.len() < probe_target {
        match stream.next().await {
            Some(Ok(chunk)) => {
                if check_buffer_limit(prefix.len(), chunk.len(), max_bytes).is_err() {
                    return text_response(
                        StatusCode::PAYLOAD_TOO_LARGE,
                        &format!("Wrapped payload exceeds {max_bytes} byte limit"),
                    );
                }
                prefix.extend_from_slice(&chunk);
            }
            Some(Err(err)) => {
                return text_response(
                    StatusCode::BAD_GATEWAY,
                    &format!("Upstream read error: {}", err.without_url()),
                );
            }
            None => break,
        }
    }

    let should_buffer = unwrapper.should_buffer_response(&prefix, content_length);
    if !should_buffer {
        if playlist_hint {
            return text_response(StatusCode::BAD_GATEWAY, "Invalid HLS manifest");
        }
        let prefix_bytes = Bytes::from(prefix);
        if client_range.is_some()
            && content_length
                .map(|len| len <= max_bytes as u64)
                .unwrap_or(false)
        {
            let mut full = prefix_bytes.to_vec();
            while let Some(item) = stream.next().await {
                match item {
                    Ok(chunk) => {
                        if check_buffer_limit(full.len(), chunk.len(), max_bytes).is_err() {
                            return text_response(
                                StatusCode::PAYLOAD_TOO_LARGE,
                                &format!("Response exceeds {max_bytes} byte limit"),
                            );
                        }
                        full.extend_from_slice(&chunk);
                    }
                    Err(err) => {
                        return text_response(
                            StatusCode::BAD_GATEWAY,
                            &format!("Upstream read error: {}", err.without_url()),
                        );
                    }
                }
            }
            return build_bytes_response(
                Bytes::from(full),
                fallback_ct.as_deref(),
                client_range.as_deref(),
                false,
            );
        }

        let tail = stream
            .map(|res| res.map_err(|err| std::io::Error::new(std::io::ErrorKind::Other, err)));
        let body = if prefix_bytes.is_empty() {
            BodyExt::boxed(StreamBody::new(tail.map(|res| res.map(Frame::data))))
        } else {
            let head = futures_util::stream::once(std::future::ready(Ok::<Bytes, std::io::Error>(
                prefix_bytes,
            )));
            BodyExt::boxed(StreamBody::new(
                head.chain(tail).map(|res| res.map(Frame::data)),
            ))
        };
        let mut builder = Response::builder()
            .status(StatusCode::OK)
            .header(ACCEPT_RANGES, "bytes");
        if let Some(ref ct) = fallback_ct {
            builder = builder.header(CONTENT_TYPE, ct);
        }
        if let Some(len) = content_length {
            builder = builder.header(CONTENT_LENGTH, len.to_string());
        }
        return finish_response(builder, body);
    }

    if let Some(len) = content_length {
        if len > max_bytes as u64 {
            return text_response(
                StatusCode::PAYLOAD_TOO_LARGE,
                &format!("Wrapped payload exceeds {max_bytes} byte limit"),
            );
        }
    }

    let mut full = prefix;
    while let Some(item) = stream.next().await {
        match item {
            Ok(chunk) => {
                if check_buffer_limit(full.len(), chunk.len(), max_bytes).is_err() {
                    return text_response(
                        StatusCode::PAYLOAD_TOO_LARGE,
                        &format!("Wrapped payload exceeds {max_bytes} byte limit"),
                    );
                }
                full.extend_from_slice(&chunk);
            }
            Err(err) => {
                return text_response(
                    StatusCode::BAD_GATEWAY,
                    &format!("Upstream read error: {}", err.without_url()),
                );
            }
        }
    }

    let unwrapped = match unwrapper.unwrap_payload(&full) {
        Ok(res) => res,
        Err(ProxyError::PayloadTooLarge { limit }) => {
            return text_response(
                StatusCode::PAYLOAD_TOO_LARGE,
                &format!("Wrapped payload exceeds {limit} byte limit"),
            );
        }
        Err(err) => {
            return text_response(StatusCode::BAD_GATEWAY, &err.to_string());
        }
    };

    let content_type = unwrapped.content_type.or(fallback_ct);
    if playlist_hint
        || hls::has_header(&unwrapped.payload)
        || hls::is_playlist(base.as_str(), content_type.as_deref())
    {
        return playlist_response(
            &state,
            &reg,
            &routes,
            &base,
            unwrapped.payload,
            Some(&cache_key),
            client_range.as_deref(),
            false,
        );
    }
    if reg.cache_tier != CacheTier::PermanentOffline {
        let _ = state.cache.put(
            reg.cache_tier,
            &cache_key,
            unwrapped.payload.clone(),
            content_type.clone(),
            write_options(&reg),
        );
    }

    build_bytes_response(
        unwrapped.payload,
        content_type.as_deref(),
        client_range.as_deref(),
        false,
    )
}

#[allow(clippy::too_many_arguments)]
async fn handle_hls_playlist_response(
    state: Arc<ServerState>,
    reg: StreamRegistration,
    routes: Arc<hls::Routes>,
    base: Url,
    mut stream: UpstreamBody,
    content_length: Option<u64>,
    client_range: Option<String>,
    cache_key: Option<String>,
) -> Response<ProxyBody> {
    if content_length.is_some_and(|len| len > hls::MAX_INPUT as u64) {
        return text_response(StatusCode::PAYLOAD_TOO_LARGE, "HLS manifest too large");
    }
    let mut buf = Vec::new();
    while let Some(item) = stream.next().await {
        let Ok(chunk) = item else {
            return text_response(StatusCode::BAD_GATEWAY, "HLS upstream read error");
        };
        if check_buffer_limit(buf.len(), chunk.len(), hls::MAX_INPUT).is_err() {
            return text_response(StatusCode::PAYLOAD_TOO_LARGE, "HLS manifest too large");
        }
        buf.extend_from_slice(&chunk);
    }
    playlist_response(
        &state,
        &reg,
        &routes,
        &base,
        Bytes::from(buf),
        cache_key.as_deref(),
        client_range.as_deref(),
        false,
    )
}

#[allow(clippy::too_many_arguments)]
fn playlist_response(
    state: &ServerState,
    reg: &StreamRegistration,
    routes: &hls::Routes,
    base: &Url,
    bytes: Bytes,
    cache_key: Option<&str>,
    client_range: Option<&str>,
    is_head: bool,
) -> Response<ProxyBody> {
    let (Ok(text), Ok(root)) = (std::str::from_utf8(&bytes), Url::parse(&reg.target_url)) else {
        return text_response(StatusCode::BAD_GATEWAY, "Invalid HLS manifest");
    };
    let manifest = match routes.rewrite(text, &root, base, state.port, &state.token) {
        Ok(value) => value,
        Err(hls::Error::Invalid) => {
            return text_response(StatusCode::BAD_GATEWAY, "Invalid HLS manifest")
        }
        Err(hls::Error::TooLarge) => {
            return text_response(StatusCode::PAYLOAD_TOO_LARGE, "HLS manifest too large")
        }
    };

    // Master playlists lack ENDLIST even for VOD. Only a media playlist determines
    // whether this seek session may cache segments.
    if !manifest.master {
        let vod = if let Some(prefix) = reg.hls_session_prefix.as_deref() {
            state.cache.record_hls_playlist(prefix, text)
        } else {
            is_vod_hls_playlist(text)
        };
        // Never store a proxy token. A redirected base cannot be reconstructed from
        // cached raw text, so re-fetch those manifests while still caching segments.
        if let Some(key) = cache_key
            .filter(|_| vod && root == *base && reg.cache_tier != CacheTier::PermanentOffline)
        {
            let _ = state.cache.put(
                reg.cache_tier,
                key,
                bytes,
                Some(hls::MIME.to_owned()),
                write_options(reg),
            );
        }
    }
    build_bytes_response(
        Bytes::from(manifest.text),
        Some(hls::MIME),
        client_range,
        is_head,
    )
}

async fn handle_bounded_cached_response(
    state: Arc<ServerState>,
    reg: StreamRegistration,
    cache_key: String,
    mut stream: UpstreamBody,
    content_type: Option<String>,
    client_range: Option<String>,
    limit: usize,
) -> Response<ProxyBody> {
    let mut buf = Vec::new();
    while let Some(item) = stream.next().await {
        match item {
            Ok(chunk) => {
                if check_buffer_limit(buf.len(), chunk.len(), limit).is_err() {
                    // Exceeds cache budget; continue streaming to the client without caching.
                    let prefix_bytes = Bytes::from(buf);
                    let chunk_bytes = chunk;
                    let head = futures_util::stream::iter([
                        Ok::<Bytes, std::io::Error>(prefix_bytes),
                        Ok::<Bytes, std::io::Error>(chunk_bytes),
                    ]);
                    let tail = stream.map(|res| {
                        res.map_err(|err| std::io::Error::new(std::io::ErrorKind::Other, err))
                    });
                    let mut builder = Response::builder()
                        .status(StatusCode::OK)
                        .header(ACCEPT_RANGES, "bytes");
                    if let Some(ref ct) = content_type {
                        builder = builder.header(CONTENT_TYPE, ct);
                    }
                    return finish_response(
                        builder,
                        BodyExt::boxed(StreamBody::new(
                            head.chain(tail).map(|res| res.map(Frame::data)),
                        )),
                    );
                }
                buf.extend_from_slice(&chunk);
            }
            Err(err) => {
                return text_response(
                    StatusCode::BAD_GATEWAY,
                    &format!("Upstream read error: {}", err.without_url()),
                );
            }
        }
    }

    let payload = Bytes::from(buf);
    let _ = state.cache.put(
        reg.cache_tier,
        &cache_key,
        payload.clone(),
        content_type.clone(),
        write_options(&reg),
    );
    build_bytes_response(
        payload,
        content_type.as_deref(),
        client_range.as_deref(),
        false,
    )
}

fn build_upstream_headers(
    reg_headers: &[(String, String)],
    range_header: Option<&str>,
) -> HeaderMap {
    let mut headers = HeaderMap::new();
    for (name, value) in reg_headers {
        if let (Ok(header_name), Ok(header_value)) = (
            HeaderName::from_bytes(name.as_bytes()),
            HeaderValue::from_str(value),
        ) {
            headers.insert(header_name, header_value);
        }
    }
    if let Some(range) = range_header {
        if let Ok(val) = HeaderValue::from_str(range) {
            headers.insert(RANGE, val);
        }
    }
    // Enforce Media profile credential isolation (strips Cookie, Authorization, etc.).
    sanitize_headers_for_profile(ClientProfile::Media, &mut headers);
    headers
}

fn build_bytes_response(
    payload: Bytes,
    content_type: Option<&str>,
    client_range: Option<&str>,
    is_head: bool,
) -> Response<ProxyBody> {
    let total_len = payload.len() as u64;
    if let Some(range_hdr) = client_range {
        match parse_single_byte_range(range_hdr, total_len) {
            Ok(range) => match slice_byte_range(&payload, range) {
                Ok(sliced) => {
                    let mut builder = Response::builder()
                        .status(StatusCode::PARTIAL_CONTENT)
                        .header(ACCEPT_RANGES, "bytes")
                        .header(CONTENT_RANGE, range.content_range_header(total_len))
                        .header(CONTENT_LENGTH, range.len().to_string());
                    if let Some(ct) = content_type {
                        builder = builder.header(CONTENT_TYPE, ct);
                    }
                    let body = if is_head {
                        empty_body()
                    } else {
                        full_body(sliced)
                    };
                    finish_response(builder, body)
                }
                Err(_) => range_not_satisfiable(total_len),
            },
            Err(_) => range_not_satisfiable(total_len),
        }
    } else {
        let mut builder = Response::builder()
            .status(StatusCode::OK)
            .header(ACCEPT_RANGES, "bytes")
            .header(CONTENT_LENGTH, total_len.to_string());
        if let Some(ct) = content_type {
            builder = builder.header(CONTENT_TYPE, ct);
        }
        let body = if is_head {
            empty_body()
        } else {
            full_body(payload)
        };
        finish_response(builder, body)
    }
}

fn build_passthrough_response(
    status: StatusCode,
    content_type: Option<&str>,
    content_length: Option<u64>,
    content_range: Option<HeaderValue>,
    accept_ranges: Option<HeaderValue>,
    is_head: bool,
    stream: UpstreamBody,
) -> Response<ProxyBody> {
    let mut builder = Response::builder().status(status);
    if let Some(ct) = content_type {
        builder = builder.header(CONTENT_TYPE, ct);
    }
    if let Some(len) = content_length {
        builder = builder.header(CONTENT_LENGTH, len.to_string());
    }
    if let Some(cr) = content_range {
        builder = builder.header(CONTENT_RANGE, cr);
    }
    if let Some(ar) = accept_ranges {
        builder = builder.header(ACCEPT_RANGES, ar);
    }
    let body = if is_head {
        empty_body()
    } else {
        let stream = stream.map(|res| {
            res.map(Frame::data)
                .map_err(|err| std::io::Error::new(std::io::ErrorKind::Other, err))
        });
        BodyExt::boxed(StreamBody::new(stream))
    };
    finish_response(builder, body)
}

fn range_not_satisfiable(total_len: u64) -> Response<ProxyBody> {
    let builder = Response::builder()
        .status(StatusCode::RANGE_NOT_SATISFIABLE)
        .header(ACCEPT_RANGES, "bytes")
        .header(CONTENT_RANGE, format!("bytes */{total_len}"))
        .header(CONTENT_TYPE, "text/plain; charset=utf-8");
    finish_response(
        builder,
        full_body(Bytes::from_static(b"Range Not Satisfiable")),
    )
}

fn text_response(status: StatusCode, msg: &str) -> Response<ProxyBody> {
    let bytes = Bytes::copy_from_slice(msg.as_bytes());
    let builder = Response::builder()
        .status(status)
        .header(CONTENT_TYPE, "text/plain; charset=utf-8")
        .header(CONTENT_LENGTH, bytes.len().to_string());
    finish_response(builder, full_body(bytes))
}

fn finish_response(builder: http::response::Builder, body: ProxyBody) -> Response<ProxyBody> {
    builder.body(body).unwrap_or_else(|_| {
        let mut resp = Response::new(full_body(Bytes::from_static(b"Internal Proxy Error")));
        *resp.status_mut() = StatusCode::INTERNAL_SERVER_ERROR;
        resp
    })
}

fn full_body(bytes: Bytes) -> ProxyBody {
    Full::new(bytes).map_err(|never| match never {}).boxed()
}

fn empty_body() -> ProxyBody {
    Empty::new().map_err(|never| match never {}).boxed()
}

fn write_options(reg: &StreamRegistration) -> CacheWriteOptions<'_> {
    CacheWriteOptions {
        incognito: reg.incognito,
        stream_cache_enabled: reg.stream_cache_enabled,
        seek_cache_enabled: reg.seek_cache_enabled,
        session_key: reg.session_key.as_deref(),
        hls_session_prefix: reg.hls_session_prefix.as_deref(),
    }
}

fn cache_key_for_registration(reg: &StreamRegistration) -> String {
    if reg.cache_tier == CacheTier::HlsVodSeek {
        if let Some(ref prefix) = reg.hls_session_prefix {
            if reg.stream_id.starts_with(prefix) {
                return reg.stream_id.clone();
            }
            return format!("{prefix}{}", reg.stream_id);
        }
    }
    reg.stream_id.clone()
}

fn extract_stream_id(path: &str) -> Option<String> {
    let raw = path.strip_prefix("/stream/")?;
    if raw.is_empty() {
        return None;
    }
    let decoded = percent_decode(raw)?;
    if decoded.is_empty() || decoded.contains('\0') {
        return None;
    }
    Some(decoded)
}

fn encode_path_segment(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    for byte in input.bytes() {
        if byte.is_ascii_alphanumeric() || matches!(byte, b'-' | b'_' | b'.' | b'~') {
            out.push(byte as char);
        } else {
            out.push('%');
            let upper = b"0123456789ABCDEF";
            out.push(upper[(byte >> 4) as usize] as char);
            out.push(upper[(byte & 0x0F) as usize] as char);
        }
    }
    out
}

fn percent_decode(input: &str) -> Option<String> {
    let bytes = input.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' {
            if i + 2 >= bytes.len() {
                return None;
            }
            let hi = hex_val(bytes[i + 1])?;
            let lo = hex_val(bytes[i + 2])?;
            out.push((hi << 4) | lo);
            i += 3;
        } else {
            out.push(bytes[i]);
            i += 1;
        }
    }
    String::from_utf8(out).ok()
}

fn hex_val(byte: u8) -> Option<u8> {
    match byte {
        b'0'..=b'9' => Some(byte - b'0'),
        b'a'..=b'f' => Some(byte - b'a' + 10),
        b'A'..=b'F' => Some(byte - b'A' + 10),
        _ => None,
    }
}
