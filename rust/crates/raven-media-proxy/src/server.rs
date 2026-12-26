use std::collections::HashMap;
use std::convert::Infallible;
use std::net::{Ipv4Addr, SocketAddr};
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
    execute_with_redirect_guard, sanitize_headers_for_profile, ClientProfile, RavenHttpPool,
    DEFAULT_MAX_REDIRECTS,
};
use tokio::net::TcpListener;
use tokio::sync::watch;
use url::Url;

use crate::auth::ProxyToken;
use crate::cache::{is_vod_hls_playlist, CacheTier, CacheWriteOptions, MediaCacheManager};
use crate::error::ProxyError;
use crate::refresh::{should_refresh_on_status, RefreshCoordinator, StreamUrlRefresher};
use crate::unwrap::{
    check_buffer_limit, parse_single_byte_range, slice_byte_range, MediaTransportUnwrapper,
};

type ProxyBody = BoxBody<Bytes, std::io::Error>;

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

struct ServerState {
    token: ProxyToken,
    pool: RavenHttpPool,
    cache: Arc<MediaCacheManager>,
    streams: Mutex<HashMap<String, StreamRegistration>>,
    refresh_coordinator: RefreshCoordinator,
}

impl ServerState {
    fn lock_streams(&self) -> std::sync::MutexGuard<'_, HashMap<String, StreamRegistration>> {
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
        let pool = RavenHttpPool::new()?;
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
        self.state.lock_streams().insert(id.clone(), reg);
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

    let Some(stream_id) = extract_stream_id(req.uri().path()) else {
        return text_response(StatusCode::NOT_FOUND, "Stream route not found");
    };

    let reg = {
        let guard = state.lock_streams();
        guard.get(&stream_id).cloned()
    };
    let Some(reg) = reg else {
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

    fetch_upstream_and_respond(state, reg, cache_key, method, client_range, is_head).await
}

async fn fetch_upstream_and_respond(
    state: Arc<ServerState>,
    reg: StreamRegistration,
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

        let upstream_headers = build_upstream_headers(
            &current_headers,
            if reg.unwrapper.is_some() {
                None
            } else {
                client_range.as_deref()
            },
        );

        let upstream_resp = match execute_with_redirect_guard(
            &state.pool,
            ClientProfile::Media,
            method.clone(),
            &parsed_url,
            upstream_headers,
            None,
            DEFAULT_MAX_REDIRECTS,
        )
        .await
        {
            Ok(resp) => resp,
            Err(err) => {
                return text_response(StatusCode::BAD_GATEWAY, &format!("Upstream error: {err}"));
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
                        {
                            let mut guard = state.lock_streams();
                            if let Some(existing) = guard.get_mut(&reg.stream_id) {
                                if existing.target_url == current_url {
                                    existing.target_url = fresh.url.clone();
                                    existing.headers = fresh.headers.clone();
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
        .or_else(|| if is_head { None } else { response.content_length() });
    let content_range = response.headers().get(CONTENT_RANGE).cloned();
    let accept_ranges = response.headers().get(ACCEPT_RANGES).cloned();
    let effective_ct = reg.content_type.clone().or(upstream_ct);

    if is_head || !status.is_success() {
        return build_passthrough_response(
            status,
            effective_ct.as_deref(),
            content_length,
            content_range,
            accept_ranges,
            is_head,
            response,
        );
    }

    if let Some(unwrapper) = reg.unwrapper.clone() {
        return handle_unwrapped_response(
            state,
            reg,
            cache_key,
            unwrapper,
            response,
            effective_ct,
            content_length,
            client_range,
        )
        .await;
    }

    let can_cache = status == StatusCode::OK
        && reg.cache_tier != CacheTier::PermanentOffline
        && state.cache.can_write(
            reg.cache_tier,
            reg.incognito,
            reg.stream_cache_enabled,
            reg.seek_cache_enabled,
        );

    if reg.cache_tier == CacheTier::HlsVodSeek && status == StatusCode::OK {
        let is_playlist = is_hls_playlist_response(&current_url, effective_ct.as_deref());
        if is_playlist {
            return handle_hls_playlist_response(
                state,
                reg,
                cache_key,
                response,
                effective_ct,
                client_range,
                can_cache,
            )
            .await;
        }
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
                    response,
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
                    response,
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
        response,
    )
}

#[allow(clippy::too_many_arguments)]
async fn handle_unwrapped_response(
    state: Arc<ServerState>,
    reg: StreamRegistration,
    cache_key: String,
    unwrapper: Arc<dyn MediaTransportUnwrapper>,
    response: reqwest::Response,
    fallback_ct: Option<String>,
    content_length: Option<u64>,
    client_range: Option<String>,
) -> Response<ProxyBody> {
    let max_bytes = unwrapper.max_buffered_bytes();
    let probe_target = unwrapper.probe_bytes().min(max_bytes);
    let mut stream = response.bytes_stream();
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
                return text_response(StatusCode::BAD_GATEWAY, &format!("Upstream read error: {err}"));
            }
            None => break,
        }
    }

    let should_buffer = unwrapper.should_buffer_response(&prefix, content_length);
    if !should_buffer {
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
                            &format!("Upstream read error: {err}"),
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
            let head = futures_util::stream::once(std::future::ready(Ok::<
                Bytes,
                std::io::Error,
            >(prefix_bytes)));
            BodyExt::boxed(StreamBody::new(head.chain(tail).map(|res| res.map(Frame::data))))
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
                return text_response(StatusCode::BAD_GATEWAY, &format!("Upstream read error: {err}"));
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

async fn handle_hls_playlist_response(
    state: Arc<ServerState>,
    reg: StreamRegistration,
    cache_key: String,
    response: reqwest::Response,
    content_type: Option<String>,
    client_range: Option<String>,
    can_cache: bool,
) -> Response<ProxyBody> {
    let limit = state
        .cache
        .tier_max_bytes(CacheTier::HlsVodSeek)
        .unwrap_or(usize::MAX);
    let mut stream = response.bytes_stream();
    let mut buf = Vec::new();
    while let Some(item) = stream.next().await {
        match item {
            Ok(chunk) => {
                if check_buffer_limit(buf.len(), chunk.len(), limit).is_err() {
                    let prefix_bytes = Bytes::from(buf);
                    let head = futures_util::stream::once(std::future::ready(Ok::<
                        Bytes,
                        std::io::Error,
                    >(prefix_bytes)));
                    let tail = stream.map(|res| {
                        res.map_err(|err| std::io::Error::new(std::io::ErrorKind::Other, err))
                    });
                    let mut builder = Response::builder().status(StatusCode::OK);
                    if let Some(ref ct) = content_type {
                        builder = builder.header(CONTENT_TYPE, ct);
                    }
                    return finish_response(
                        builder,
                        BodyExt::boxed(StreamBody::new(head.chain(tail).map(|res| res.map(Frame::data)))),
                    );
                }
                buf.extend_from_slice(&chunk);
            }
            Err(err) => {
                return text_response(StatusCode::BAD_GATEWAY, &format!("Upstream read error: {err}"));
            }
        }
    }

    let bytes = Bytes::from(buf);
    if let Ok(text) = std::str::from_utf8(&bytes) {
        let is_vod = if let Some(prefix) = reg.hls_session_prefix.as_deref() {
            state.cache.record_hls_playlist(prefix, text)
        } else {
            is_vod_hls_playlist(text)
        };
        if can_cache && is_vod {
            let _ = state.cache.put(
                CacheTier::HlsVodSeek,
                &cache_key,
                bytes.clone(),
                content_type.clone(),
                write_options(&reg),
            );
        }
    }

    build_bytes_response(
        bytes,
        content_type.as_deref(),
        client_range.as_deref(),
        false,
    )
}

async fn handle_bounded_cached_response(
    state: Arc<ServerState>,
    reg: StreamRegistration,
    cache_key: String,
    response: reqwest::Response,
    content_type: Option<String>,
    client_range: Option<String>,
    limit: usize,
) -> Response<ProxyBody> {
    let mut stream = response.bytes_stream();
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
                        BodyExt::boxed(StreamBody::new(head.chain(tail).map(|res| res.map(Frame::data)))),
                    );
                }
                buf.extend_from_slice(&chunk);
            }
            Err(err) => {
                return text_response(StatusCode::BAD_GATEWAY, &format!("Upstream read error: {err}"));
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

fn build_upstream_headers(reg_headers: &[(String, String)], range_header: Option<&str>) -> HeaderMap {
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
    response: reqwest::Response,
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
        let stream = response.bytes_stream().map(|res| {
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
    finish_response(builder, full_body(Bytes::from_static(b"Range Not Satisfiable")))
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

fn is_hls_playlist_response(url: &str, content_type: Option<&str>) -> bool {
    let base_url = url.split('?').next().unwrap_or(url);
    let base_url = base_url.split('#').next().unwrap_or(base_url);
    if base_url.to_ascii_lowercase().ends_with(".m3u8") {
        return true;
    }
    content_type
        .map(|ct| {
            let lower = ct.to_ascii_lowercase();
            lower.contains("mpegurl")
        })
        .unwrap_or(false)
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
