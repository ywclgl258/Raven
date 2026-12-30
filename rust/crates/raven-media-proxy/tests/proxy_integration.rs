use std::collections::HashMap;
use std::convert::Infallible;
use std::net::{Ipv4Addr, SocketAddr};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};

use bytes::Bytes;
use http::header::{ACCEPT_RANGES, AUTHORIZATION, CONTENT_LENGTH, CONTENT_RANGE, CONTENT_TYPE, COOKIE, RANGE, REFERER, USER_AGENT};
use http::{Method, Request, Response, StatusCode};
use http_body_util::{BodyExt, Empty, Full};
use hyper::body::Incoming;
use hyper::server::conn::http1;
use hyper::service::service_fn;
use hyper_util::rt::TokioIo;
use raven_media_proxy::{
    parse_single_byte_range, BoxFuture, CacheTier, LocalMediaProxyServer, MediaCacheManager,
    PngHeaderUnwrapper, ProxyError, RefreshedStreamTarget, StreamRegistration, StreamUrlRefresher,
    PNG_CHUNK_IEND, PNG_SIGNATURE,
};
use tokio::net::TcpListener;
use tokio::sync::watch;

type TestBody = http_body_util::combinators::BoxBody<Bytes, Infallible>;

fn full(data: impl Into<Bytes>) -> TestBody {
    Full::new(data.into()).boxed()
}

fn empty() -> TestBody {
    Empty::new().boxed()
}

#[derive(Clone)]
struct RecordedRequest {
    method: Method,
    path: String,
    query: Option<String>,
    headers: HashMap<String, String>,
}

struct MockUpstream {
    port: u16,
    requests: Arc<Mutex<Vec<RecordedRequest>>>,
    shutdown_tx: watch::Sender<bool>,
}

impl MockUpstream {
    async fn start<F>(handler: F) -> Self
    where
        F: Fn(RecordedRequest) -> Response<TestBody> + Send + Sync + 'static,
    {
        let listener = TcpListener::bind(SocketAddr::from((Ipv4Addr::LOCALHOST, 0)))
            .await
            .unwrap();
        let port = listener.local_addr().unwrap().port();
        let requests = Arc::new(Mutex::new(Vec::new()));
        let handler = Arc::new(handler);
        let (shutdown_tx, mut shutdown_rx) = watch::channel(false);

        let task_reqs = Arc::clone(&requests);
        let task_handler = Arc::clone(&handler);
        tokio::spawn(async move {
            loop {
                tokio::select! {
                    changed = shutdown_rx.changed() => {
                        if changed.is_err() || *shutdown_rx.borrow() {
                            break;
                        }
                    }
                    accepted = listener.accept() => {
                        let Ok((stream, _)) = accepted else { continue };
                        let reqs = Arc::clone(&task_reqs);
                        let h = Arc::clone(&task_handler);
                        tokio::spawn(async move {
                            let io = TokioIo::new(stream);
                            let svc = service_fn(move |req: Request<Incoming>| {
                                let reqs = Arc::clone(&reqs);
                                let h = Arc::clone(&h);
                                async move {
                                    let mut hdrs = HashMap::new();
                                    for (name, val) in req.headers() {
                                        if let Ok(s) = val.to_str() {
                                            hdrs.insert(name.as_str().to_ascii_lowercase(), s.to_owned());
                                        }
                                    }
                                    let rec = RecordedRequest {
                                        method: req.method().clone(),
                                        path: req.uri().path().to_owned(),
                                        query: req.uri().query().map(str::to_owned),
                                        headers: hdrs,
                                    };
                                    reqs.lock().unwrap().push(rec.clone());
                                    Ok::<_, Infallible>(h(rec))
                                }
                            });
                            let _ = http1::Builder::new().serve_connection(io, svc).await;
                        });
                    }
                }
            }
        });

        Self {
            port,
            requests,
            shutdown_tx,
        }
    }

    fn url(&self, path: &str) -> String {
        format!("http://127.0.0.1:{}{path}", self.port)
    }

    fn recorded(&self) -> Vec<RecordedRequest> {
        self.requests.lock().unwrap().clone()
    }
}

impl Drop for MockUpstream {
    fn drop(&mut self) {
        let _ = self.shutdown_tx.send(true);
    }
}

fn build_png_with_trailing(trailing: &[u8]) -> Vec<u8> {
    let mut out = Vec::new();
    out.extend_from_slice(PNG_SIGNATURE);
    let push_chunk = |buf: &mut Vec<u8>, kind: &[u8; 4], data: &[u8]| {
        buf.extend_from_slice(&(data.len() as u32).to_be_bytes());
        buf.extend_from_slice(kind);
        buf.extend_from_slice(data);
        buf.extend_from_slice(&0u32.to_be_bytes());
    };
    push_chunk(&mut out, b"IHDR", &[0, 0, 0, 1, 0, 0, 0, 1, 8, 2, 0, 0, 0]);
    push_chunk(&mut out, PNG_CHUNK_IEND, &[]);
    out.extend_from_slice(trailing);
    out
}

fn local_test_client() -> reqwest::Client {
    reqwest::Client::builder().no_proxy().build().unwrap()
}

struct CountingRefresher {
    calls: AtomicUsize,
    new_url: String,
}

impl StreamUrlRefresher for CountingRefresher {
    fn refresh(
        &self,
        _stream_id: &str,
        _failed_url: &str,
        _status: u16,
    ) -> BoxFuture<'_, Result<RefreshedStreamTarget, ProxyError>> {
        let new_url = self.new_url.clone();
        Box::pin(async move {
            self.calls.fetch_add(1, Ordering::SeqCst);
            Ok(RefreshedStreamTarget {
                url: new_url,
                headers: vec![("Referer".to_owned(), "https://fresh.example/".to_owned())],
            })
        })
    }
}

#[tokio::test]
async fn loopback_auth_accepts_query_and_bearer_and_rejects_missing_or_wrong() {
    let upstream = MockUpstream::start(|_| {
        Response::builder()
            .status(StatusCode::OK)
            .header(CONTENT_TYPE, "video/mp4")
            .header(CONTENT_LENGTH, "5")
            .body(full("hello"))
            .unwrap()
    })
    .await;

    let proxy = LocalMediaProxyServer::start().await.unwrap();
    let proxy_url = proxy.register_stream(StreamRegistration::new("ep1", upstream.url("/v.mp4")));
    assert!(proxy_url.starts_with(&format!("http://127.0.0.1:{}/stream/ep1?token=", proxy.port())));
    assert_eq!(proxy.token().as_str().len(), 64);

    let client = local_test_client();

    // Valid query token -> 200
    let ok_query = client.get(&proxy_url).send().await.unwrap();
    assert_eq!(ok_query.status(), StatusCode::OK);
    assert_eq!(ok_query.text().await.unwrap(), "hello");

    // Valid Bearer header -> 200
    let bare_url = format!("http://127.0.0.1:{}/stream/ep1", proxy.port());
    let ok_bearer = client
        .get(&bare_url)
        .header(AUTHORIZATION, format!("Bearer {}", proxy.token().as_str()))
        .send()
        .await
        .unwrap();
    assert_eq!(ok_bearer.status(), StatusCode::OK);
    assert_eq!(ok_bearer.text().await.unwrap(), "hello");

    // Missing token -> 403
    let missing = client.get(&bare_url).send().await.unwrap();
    assert_eq!(missing.status(), StatusCode::FORBIDDEN);

    // Wrong token -> 403
    let wrong = client
        .get(format!("{bare_url}?token={}", "0".repeat(64)))
        .send()
        .await
        .unwrap();
    assert_eq!(wrong.status(), StatusCode::FORBIDDEN);

    // Truncated token -> 403
    let truncated = client
        .get(format!("{bare_url}?token={}", &proxy.token().as_str()[..32]))
        .send()
        .await
        .unwrap();
    assert_eq!(truncated.status(), StatusCode::FORBIDDEN);

    proxy.shutdown();
}

#[tokio::test]
async fn injects_allowed_headers_and_strictly_strips_cookie_and_authorization() {
    let upstream = MockUpstream::start(|_| {
        Response::builder()
            .status(StatusCode::OK)
            .header(CONTENT_TYPE, "application/octet-stream")
            .body(full("ok"))
            .unwrap()
    })
    .await;

    let proxy = LocalMediaProxyServer::start().await.unwrap();
    let mut reg = StreamRegistration::new("hdr", upstream.url("/video.mp4"));
    reg.headers = vec![
        ("User-Agent".to_owned(), "RavenPlayer/2.0".to_owned()),
        ("Referer".to_owned(), "https://site.example/watch/1".to_owned()),
        ("Origin".to_owned(), "https://site.example".to_owned()),
        ("Cookie".to_owned(), "session=secret-from-reg".to_owned()),
        ("Authorization".to_owned(), "Bearer secret-from-reg".to_owned()),
    ];
    let url = proxy.register_stream(reg);

    let client = local_test_client();
    let resp = client
        .get(&url)
        .header(COOKIE, "session=secret-from-client")
        .header(AUTHORIZATION, format!("Bearer {}", proxy.token().as_str()))
        .send()
        .await
        .unwrap();
    assert_eq!(resp.status(), StatusCode::OK);

    let captured = upstream.recorded();
    assert_eq!(captured.len(), 1);
    let h = &captured[0].headers;
    assert_eq!(h.get(USER_AGENT.as_str()).map(String::as_str), Some("RavenPlayer/2.0"));
    assert_eq!(
        h.get(REFERER.as_str()).map(String::as_str),
        Some("https://site.example/watch/1")
    );
    assert_eq!(h.get("origin").map(String::as_str), Some("https://site.example"));
    assert!(!h.contains_key("cookie"));
    assert!(!h.contains_key("authorization"));

    proxy.shutdown();
}

#[tokio::test]
async fn supports_get_head_and_range_requests_including_416() {
    let payload = Bytes::from_static(b"0123456789");
    let p_clone = payload.clone();
    let upstream = MockUpstream::start(move |req| {
        if req.method == Method::HEAD {
            return Response::builder()
                .status(StatusCode::OK)
                .header(CONTENT_TYPE, "video/mp4")
                .header(CONTENT_LENGTH, p_clone.len().to_string())
                .header(ACCEPT_RANGES, "bytes")
                .body(empty())
                .unwrap();
        }
        if let Some(range_hdr) = req.headers.get("range") {
            match parse_single_byte_range(range_hdr, p_clone.len() as u64) {
                Ok(r) => {
                    let s = r.start as usize;
                    let e = r.end as usize;
                    return Response::builder()
                        .status(StatusCode::PARTIAL_CONTENT)
                        .header(CONTENT_TYPE, "video/mp4")
                        .header(ACCEPT_RANGES, "bytes")
                        .header(CONTENT_RANGE, r.content_range_header(p_clone.len() as u64))
                        .header(CONTENT_LENGTH, r.len().to_string())
                        .body(full(p_clone.slice(s..=e)))
                        .unwrap();
                }
                Err(_) => {
                    return Response::builder()
                        .status(StatusCode::RANGE_NOT_SATISFIABLE)
                        .header(CONTENT_RANGE, format!("bytes */{}", p_clone.len()))
                        .body(empty())
                        .unwrap();
                }
            }
        }
        Response::builder()
            .status(StatusCode::OK)
            .header(CONTENT_TYPE, "video/mp4")
            .header(CONTENT_LENGTH, p_clone.len().to_string())
            .header(ACCEPT_RANGES, "bytes")
            .body(full(p_clone.clone()))
            .unwrap()
    })
    .await;

    let proxy = LocalMediaProxyServer::start().await.unwrap();
    let url = proxy.register_stream(StreamRegistration::new("r1", upstream.url("/file.mp4")));
    let client = local_test_client();

    let head = client.head(&url).send().await.unwrap();
    assert_eq!(head.status(), StatusCode::OK);
    assert_eq!(head.headers().get(CONTENT_LENGTH).unwrap(), "10");
    assert!(head.bytes().await.unwrap().is_empty());

    let r1 = client.get(&url).header(RANGE, "bytes=2-5").send().await.unwrap();
    assert_eq!(r1.status(), StatusCode::PARTIAL_CONTENT);
    assert_eq!(r1.headers().get(CONTENT_RANGE).unwrap(), "bytes 2-5/10");
    assert_eq!(r1.text().await.unwrap(), "2345");

    let r2 = client.get(&url).header(RANGE, "bytes=5-").send().await.unwrap();
    assert_eq!(r2.status(), StatusCode::PARTIAL_CONTENT);
    assert_eq!(r2.text().await.unwrap(), "56789");

    let r3 = client.get(&url).header(RANGE, "bytes=-4").send().await.unwrap();
    assert_eq!(r3.status(), StatusCode::PARTIAL_CONTENT);
    assert_eq!(r3.text().await.unwrap(), "6789");

    let r_bad = client.get(&url).header(RANGE, "bytes=20-25").send().await.unwrap();
    assert_eq!(r_bad.status(), StatusCode::RANGE_NOT_SATISFIABLE);

    proxy.shutdown();
}

#[tokio::test]
async fn permanent_offline_serves_cached_bytes_and_never_contacts_upstream_on_miss() {
    let upstream = MockUpstream::start(|_| {
        Response::builder()
            .status(StatusCode::OK)
            .body(full("should-not-be-called"))
            .unwrap()
    })
    .await;

    let proxy = LocalMediaProxyServer::start().await.unwrap();
    proxy
        .cache()
        .put_permanent(
            "offline-hit",
            Bytes::from_static(b"offline-data"),
            Some("video/mp4".to_owned()),
        )
        .unwrap();

    let mut hit_reg = StreamRegistration::new("offline-hit", upstream.url("/a.mp4"));
    hit_reg.cache_tier = CacheTier::PermanentOffline;
    hit_reg.allow_upstream = false;
    let hit_url = proxy.register_stream(hit_reg);

    let mut miss_reg = StreamRegistration::new("offline-miss", upstream.url("/b.mp4"));
    miss_reg.cache_tier = CacheTier::PermanentOffline;
    miss_reg.allow_upstream = false;
    let miss_url = proxy.register_stream(miss_reg);

    let client = local_test_client();
    let hit_resp = client.get(&hit_url).send().await.unwrap();
    assert_eq!(hit_resp.status(), StatusCode::OK);
    assert_eq!(hit_resp.text().await.unwrap(), "offline-data");

    let miss_resp = client.get(&miss_url).send().await.unwrap();
    assert_eq!(miss_resp.status(), StatusCode::NOT_FOUND);
    assert_eq!(upstream.recorded().len(), 0);

    proxy.shutdown();
}

#[tokio::test]
async fn optional_stream_respects_cache_toggle_and_incognito() {
    let upstream = MockUpstream::start(|_| {
        Response::builder()
            .status(StatusCode::OK)
            .header(CONTENT_TYPE, "video/mp4")
            .header(CONTENT_LENGTH, "4")
            .body(full("data"))
            .unwrap()
    })
    .await;

    let proxy = LocalMediaProxyServer::start().await.unwrap();
    let client = local_test_client();

    // 1. Toggle disabled -> never cached (2 upstream hits).
    let mut reg_off = StreamRegistration::new("s-off", upstream.url("/off.mp4"));
    reg_off.cache_tier = CacheTier::OptionalStream;
    reg_off.stream_cache_enabled = false;
    let url_off = proxy.register_stream(reg_off);
    assert_eq!(client.get(&url_off).send().await.unwrap().text().await.unwrap(), "data");
    assert_eq!(client.get(&url_off).send().await.unwrap().text().await.unwrap(), "data");
    assert_eq!(
        proxy.cache().tier_entry_count(CacheTier::OptionalStream),
        0
    );

    // 2. Incognito -> never cached even when toggle is enabled.
    let mut reg_incog = StreamRegistration::new("s-incog", upstream.url("/incog.mp4"));
    reg_incog.cache_tier = CacheTier::OptionalStream;
    reg_incog.stream_cache_enabled = true;
    reg_incog.incognito = true;
    let url_incog = proxy.register_stream(reg_incog);
    assert_eq!(client.get(&url_incog).send().await.unwrap().text().await.unwrap(), "data");
    assert_eq!(
        proxy.cache().tier_entry_count(CacheTier::OptionalStream),
        0
    );

    // 3. Enabled & non-incognito -> second request hits cache.
    let mut reg_on = StreamRegistration::new("s-on", upstream.url("/on.mp4"));
    reg_on.cache_tier = CacheTier::OptionalStream;
    reg_on.stream_cache_enabled = true;
    reg_on.incognito = false;
    let url_on = proxy.register_stream(reg_on);
    let before = upstream.recorded().len();
    assert_eq!(client.get(&url_on).send().await.unwrap().text().await.unwrap(), "data");
    assert_eq!(client.get(&url_on).send().await.unwrap().text().await.unwrap(), "data");
    assert_eq!(upstream.recorded().len() - before, 1);
    assert_eq!(
        proxy.cache().tier_entry_count(CacheTier::OptionalStream),
        1
    );

    proxy.shutdown();
}

#[tokio::test]
async fn hls_vod_seek_caches_vod_refuses_live_and_purges_on_lease_drop() {
    let vod_m3u8 = "#EXTM3U\n#EXTINF:6.0,\nseg0.ts\n#EXT-X-ENDLIST\n";
    let live_m3u8 = "#EXTM3U\n#EXTINF:6.0,\nseg0.ts\n";
    let upstream = MockUpstream::start(move |req| match req.path.as_str() {
        "/vod.m3u8" => Response::builder()
            .status(StatusCode::OK)
            .header(CONTENT_TYPE, "application/vnd.apple.mpegurl")
            .body(full(vod_m3u8))
            .unwrap(),
        "/live.m3u8" => Response::builder()
            .status(StatusCode::OK)
            .header(CONTENT_TYPE, "application/vnd.apple.mpegurl")
            .body(full(live_m3u8))
            .unwrap(),
        _ => Response::builder()
            .status(StatusCode::OK)
            .header(CONTENT_TYPE, "video/mp2t")
            .body(full("ts-segment-bytes"))
            .unwrap(),
    })
    .await;

    let cache = Arc::new(MediaCacheManager::new());
    let proxy = LocalMediaProxyServer::start_with(
        raven_net::RavenHttpPool::new().unwrap(),
        Arc::clone(&cache),
        raven_media_proxy::ProxyToken::generate(),
    )
    .await
    .unwrap();
    let client = local_test_client();

    // VOD session
    let lease = cache.acquire_hls_lease("vod-1|");
    let mut vod_pl = StreamRegistration::new("vod-pl", upstream.url("/vod.m3u8"));
    vod_pl.cache_tier = CacheTier::HlsVodSeek;
    vod_pl.seek_cache_enabled = true;
    vod_pl.hls_session_prefix = Some("vod-1|".to_owned());
    let vod_pl_url = proxy.register_stream(vod_pl);

    let mut vod_seg = StreamRegistration::new("seg0.ts", upstream.url("/seg0.ts"));
    vod_seg.cache_tier = CacheTier::HlsVodSeek;
    vod_seg.seek_cache_enabled = true;
    vod_seg.hls_session_prefix = Some("vod-1|".to_owned());
    let vod_seg_url = proxy.register_stream(vod_seg);

    assert_eq!(client.get(&vod_pl_url).send().await.unwrap().status(), StatusCode::OK);
    assert_eq!(cache.is_hls_session_vod("vod-1|"), Some(true));
    assert_eq!(client.get(&vod_seg_url).send().await.unwrap().status(), StatusCode::OK);
    assert!(cache.get(CacheTier::HlsVodSeek, "vod-1|seg0.ts", None).is_some());

    // Live session
    let mut live_pl = StreamRegistration::new("live-pl", upstream.url("/live.m3u8"));
    live_pl.cache_tier = CacheTier::HlsVodSeek;
    live_pl.seek_cache_enabled = true;
    live_pl.hls_session_prefix = Some("live-1|".to_owned());
    let live_pl_url = proxy.register_stream(live_pl);

    let mut live_seg = StreamRegistration::new("live-seg0.ts", upstream.url("/seg0.ts"));
    live_seg.cache_tier = CacheTier::HlsVodSeek;
    live_seg.seek_cache_enabled = true;
    live_seg.hls_session_prefix = Some("live-1|".to_owned());
    let live_seg_url = proxy.register_stream(live_seg);

    assert_eq!(client.get(&live_pl_url).send().await.unwrap().status(), StatusCode::OK);
    assert_eq!(cache.is_hls_session_vod("live-1|"), Some(false));
    assert_eq!(client.get(&live_seg_url).send().await.unwrap().status(), StatusCode::OK);
    assert!(cache.get(CacheTier::HlsVodSeek, "live-1|live-seg0.ts", None).is_none());

    // Dropping lease purges VOD session prefix immediately.
    drop(lease);
    assert!(cache.get(CacheTier::HlsVodSeek, "vod-1|seg0.ts", None).is_none());
    assert!(cache.get(CacheTier::HlsVodSeek, "vod-1|vod-pl", None).is_none());

    proxy.shutdown();
}

#[tokio::test]
async fn png_unwrapper_rewrites_content_type_slices_ranges_and_rejects_oversized() {
    let mp4_payload = b"\x00\x00\x00\x18ftypisom0123456789";
    let wrapped = Bytes::from(build_png_with_trailing(mp4_payload));
    let w_clone = wrapped.clone();

    let upstream = MockUpstream::start(move |_| {
        Response::builder()
            .status(StatusCode::OK)
            .header(CONTENT_TYPE, "image/png")
            .header(CONTENT_LENGTH, w_clone.len().to_string())
            .body(full(w_clone.clone()))
            .unwrap()
    })
    .await;

    let proxy = LocalMediaProxyServer::start().await.unwrap();
    let mut reg = StreamRegistration::new("png-vid", upstream.url("/seg.png"));
    reg.unwrapper = Some(Arc::new(PngHeaderUnwrapper::new()));
    let url = proxy.register_stream(reg);

    let client = local_test_client();
    let resp = client.get(&url).send().await.unwrap();
    assert_eq!(resp.status(), StatusCode::OK);
    assert_eq!(resp.headers().get(CONTENT_TYPE).unwrap(), "video/mp4");
    assert_eq!(
        resp.headers().get(CONTENT_LENGTH).unwrap(),
        &mp4_payload.len().to_string()
    );
    assert_eq!(resp.bytes().await.unwrap().as_ref(), mp4_payload);

    // Range applies to the UNWRAPPED payload bytes.
    let range_resp = client
        .get(&url)
        .header(RANGE, "bytes=4-7")
        .send()
        .await
        .unwrap();
    assert_eq!(range_resp.status(), StatusCode::PARTIAL_CONTENT);
    assert_eq!(range_resp.text().await.unwrap(), "ftyp");

    // Oversized cap -> 413 Payload Too Large.
    let mut capped_reg = StreamRegistration::new("png-big", upstream.url("/seg.png"));
    capped_reg.unwrapper = Some(Arc::new(PngHeaderUnwrapper::with_limits(None, 16)));
    let capped_url = proxy.register_stream(capped_reg);
    let too_big = client.get(&capped_url).send().await.unwrap();
    assert_eq!(too_big.status(), StatusCode::PAYLOAD_TOO_LARGE);

    proxy.shutdown();
}

#[tokio::test]
async fn upstream_403_and_410_trigger_single_refresh_retry_and_stop_after_one() {
    let upstream = MockUpstream::start(|req| match req.path.as_str() {
        "/expired-403" => Response::builder()
            .status(StatusCode::FORBIDDEN)
            .body(full("expired"))
            .unwrap(),
        "/expired-410" => Response::builder()
            .status(StatusCode::GONE)
            .body(full("gone"))
            .unwrap(),
        "/fresh" => Response::builder()
            .status(StatusCode::OK)
            .header(CONTENT_TYPE, "video/mp4")
            .body(full("fresh-stream"))
            .unwrap(),
        "/still-403" => Response::builder()
            .status(StatusCode::FORBIDDEN)
            .body(full("still-forbidden"))
            .unwrap(),
        _ => Response::builder()
            .status(StatusCode::NOT_FOUND)
            .body(empty())
            .unwrap(),
    })
    .await;

    let proxy = LocalMediaProxyServer::start().await.unwrap();
    let client = local_test_client();

    // 403 -> refresh once -> 200
    let r403 = Arc::new(CountingRefresher {
        calls: AtomicUsize::new(0),
        new_url: upstream.url("/fresh"),
    });
    let mut reg403 = StreamRegistration::new("s403", upstream.url("/expired-403"));
    reg403.refresher = Some(r403.clone());
    let u403 = proxy.register_stream(reg403);
    let resp403 = client.get(&u403).send().await.unwrap();
    assert_eq!(resp403.status(), StatusCode::OK);
    assert_eq!(resp403.text().await.unwrap(), "fresh-stream");
    assert_eq!(r403.calls.load(Ordering::SeqCst), 1);

    // 410 -> refresh once -> 200
    let r410 = Arc::new(CountingRefresher {
        calls: AtomicUsize::new(0),
        new_url: upstream.url("/fresh"),
    });
    let mut reg410 = StreamRegistration::new("s410", upstream.url("/expired-410"));
    reg410.refresher = Some(r410.clone());
    let u410 = proxy.register_stream(reg410);
    let resp410 = client.get(&u410).send().await.unwrap();
    assert_eq!(resp410.status(), StatusCode::OK);
    assert_eq!(resp410.text().await.unwrap(), "fresh-stream");
    assert_eq!(r410.calls.load(Ordering::SeqCst), 1);

    // Refreshed URL still returns 403 -> stop after 1 retry and return 403.
    let r_fail = Arc::new(CountingRefresher {
        calls: AtomicUsize::new(0),
        new_url: upstream.url("/still-403"),
    });
    let mut reg_fail = StreamRegistration::new("sfail", upstream.url("/expired-403"));
    reg_fail.refresher = Some(r_fail.clone());
    let u_fail = proxy.register_stream(reg_fail);
    let resp_fail = client.get(&u_fail).send().await.unwrap();
    assert_eq!(resp_fail.status(), StatusCode::FORBIDDEN);
    assert_eq!(r_fail.calls.load(Ordering::SeqCst), 1);

    proxy.shutdown();
}

#[tokio::test]
async fn hls_nested_playlists_rewrite_relative_and_absolute_uris_only_on_demand() {
    let upstream = MockUpstream::start(|req| {
        let mut response = Response::builder();
        let value = match req.path.as_str() {
            "/watch" => {
                response = response.status(302).header("location", "/dir/master.m3u8");
                String::new()
            }
            "/dir/master.m3u8" => format!(
                "\u{feff}#EXTM3U\r\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a,b\",URI=\"//{}/audio.m3u8\"\r\n#EXT-X-STREAM-INF:BANDWIDTH=99000,AUDIO=\"a,b\"\r\nsub/video?sig=one\r\n",
                req.headers["host"]
            ),
            "/dir/sub/video" => format!(
                "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"../k?a=1,2\"\n#EXT-X-MAP:URI=\"/init.mp4\",BYTERANGE=\"42@0\"\n#EXTINF:4.0,\nhttp://{}/part.ts?sig=two\n#EXT-X-ENDLIST\n",
                req.headers["host"]
            ),
            "/dir/k" => "private key fixture".to_owned(),
            "/init.mp4" => "init".to_owned(),
            "/part.ts" => {
                assert_eq!(req.headers["range"], "bytes=1-3");
                response = response.status(206).header(CONTENT_RANGE, "bytes 1-3/5");
                "abc".to_owned()
            }
            "/audio.m3u8" => "#EXTM3U\n#EXTINF:4,\nsound.aac\n".to_owned(),
            _ => panic!("unmapped upstream path"),
        };
        response.body(full(value)).unwrap()
    })
    .await;
    let proxy = LocalMediaProxyServer::start().await.unwrap();
    let mut reg = StreamRegistration::new("episode / 一", upstream.url("/watch"));
    reg.headers = vec![
        ("Cookie".into(), "secret=value".into()),
        ("Authorization".into(), "Bearer secret".into()),
        ("X-Api-Key".into(), "secret".into()),
        ("User-Agent".into(), "Raven fixture".into()),
    ];
    let entry = proxy.register_stream(reg.clone());
    let client = local_test_client();
    let master = client
        .get(entry)
        .send()
        .await
        .unwrap()
        .text()
        .await
        .unwrap();
    assert!(!master.contains("sig=one") && !master.contains(&upstream.url("")));
    assert!(master.contains("GROUP-ID=\"a,b\""));
    assert_eq!(upstream.recorded().len(), 2);
    let video = master.lines().last().unwrap();
    let audio = master
        .split("URI=\"")
        .nth(1)
        .unwrap()
        .split('"')
        .next()
        .unwrap();
    assert!(audio.starts_with(&format!("http://127.0.0.1:{}/hls/", proxy.port())));
    assert!(video.contains(".m3u8?token="));
    let media = client
        .get(video)
        .send()
        .await
        .unwrap()
        .text()
        .await
        .unwrap();
    assert!(!media.contains("sig=two") && !media.contains("a=1,2"));
    assert_eq!(upstream.recorded().len(), 3);
    let attrs: Vec<_> = media
        .split("URI=\"")
        .skip(1)
        .map(|v| v.split('"').next().unwrap())
        .collect();
    assert_eq!(attrs.len(), 2);
    assert_eq!(
        client
            .get(attrs[0])
            .send()
            .await
            .unwrap()
            .text()
            .await
            .unwrap(),
        "private key fixture"
    );
    assert_eq!(
        client
            .get(attrs[1])
            .send()
            .await
            .unwrap()
            .text()
            .await
            .unwrap(),
        "init"
    );
    let segment = media.lines().find(|s| !s.starts_with('#')).unwrap();
    let bare = segment.split('?').next().unwrap();
    assert_eq!(
        client.get(bare).send().await.unwrap().status(),
        StatusCode::FORBIDDEN
    );
    let fake = segment.replace(".ts?token=", "x.ts?token=");
    assert_eq!(
        client.get(fake).send().await.unwrap().status(),
        StatusCode::NOT_FOUND
    );
    let part = client
        .get(segment)
        .header(RANGE, "bytes=1-3")
        .send()
        .await
        .unwrap();
    assert_eq!(part.status(), StatusCode::PARTIAL_CONTENT);
    assert_eq!(part.text().await.unwrap(), "abc");
    assert_eq!(upstream.recorded().len(), 6);
    for req in upstream.recorded() {
        assert!(!req.headers.contains_key("cookie"));
        assert!(!req.headers.contains_key("authorization"));
        assert!(!req.headers.contains_key("x-api-key"));
        assert_eq!(req.headers["user-agent"], "Raven fixture");
        let query = match req.path.as_str() {
            "/dir/sub/video" => Some("sig=one"),
            "/dir/k" => Some("a=1,2"),
            "/part.ts" => Some("sig=two"),
            _ => None,
        };
        assert_eq!(req.query.as_deref(), query);
    }
    proxy.unregister_stream(&reg.stream_id);
    assert_eq!(
        client.get(video).send().await.unwrap().status(),
        StatusCode::NOT_FOUND
    );
    proxy.register_stream(reg);
    assert_eq!(
        client.get(segment).send().await.unwrap().status(),
        StatusCode::NOT_FOUND
    );
    assert_eq!(upstream.recorded().len(), 6);
}

#[tokio::test]
async fn hls_rejects_invalid_destinations_partial_manifests_and_oversize() {
    let private = MockUpstream::start(|_| Response::new(full("not allowed"))).await;
    let blocked = private.url("/private");
    let upstream = MockUpstream::start(move |req| {
        let mut response = Response::builder();
        let text = match req.path.as_str() {
            "/evil.m3u8" => format!("#EXTM3U\n#EXT-X-MAP:URI=\"{}\"\n", blocked),
            "/redirect.m3u8" => "#EXTM3U\nhop.ts\n".into(),
            "/hop.ts" => {
                response = response.status(307).header("location", &blocked);
                String::new()
            }
            "/short.m3u8" => {
                response = response.status(206);
                "#EXTM3U\nuntrusted.ts\n".into()
            }
            "/unknown" => "#EXTM3U\nfile:///not-a-media-resource\n".into(),
            "/user.m3u8" => "#EXTM3U\nhttps://user:test@example.org/segment\n".into(),
            "/malformed.m3u8" => "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"unclosed\n".into(),
            "/bad-value.m3u8" => "#EXTM3U\n#EXT-X-MAP:URI=http://127.0.0.1\n".into(),
            "/bad-line.m3u8" => "#EXTM3U\n#EXTINF:4,\rhttp://127.0.0.1/foo\n".into(),
            "/variable.m3u8" => "#EXTM3U\n{$base}/seg.ts\n".into(),
            "/bad-content.m3u8" => "untrusted.ts\n".into(),
            "/large.m3u8" => format!("#EXTM3U\n#{}\n", "x".repeat(2 * 1024 * 1024)),
            "/long.m3u8" => format!("#EXTM3U\n{}.ts\n", "x".repeat(8200)),
            _ => panic!("unexpected upstream request"),
        };
        response.body(full(text)).unwrap()
    })
    .await;
    let proxy = LocalMediaProxyServer::start().await.unwrap();
    let client = local_test_client();
    for path in [
        "/evil.m3u8",
        "/unknown",
        "/user.m3u8",
        "/short.m3u8",
        "/malformed.m3u8",
        "/bad-value.m3u8",
        "/bad-line.m3u8",
        "/variable.m3u8",
        "/bad-content.m3u8",
        "/large.m3u8",
        "/long.m3u8",
    ] {
        let entry = proxy.register_stream(StreamRegistration::new("fail", upstream.url(path)));
        let result = client.get(&entry).send().await.unwrap();
        let expected = match path {
            "/large.m3u8" | "/long.m3u8" => StatusCode::PAYLOAD_TOO_LARGE,
            _ => StatusCode::BAD_GATEWAY,
        };
        assert_eq!(result.status(), expected, "{path}");
        let body = result.text().await.unwrap();
        assert!(!body.contains("http") && !body.contains(proxy.token().as_str()));
    }
    let entry = proxy.register_stream(StreamRegistration::new(
        "redirect",
        upstream.url("/redirect.m3u8"),
    ));
    let text = client
        .get(entry)
        .send()
        .await
        .unwrap()
        .text()
        .await
        .unwrap();
    let segment = text.lines().last().unwrap();
    assert_eq!(
        client.get(segment).send().await.unwrap().status(),
        StatusCode::BAD_GATEWAY
    );
    assert!(private.recorded().is_empty());
}

#[test]
fn media_targets_reject_local_private_and_downgrade_hops() {
    use raven_media_proxy::{allowed_media_target, is_hls_playlist};
    use url::Url;
    let root = Url::parse("https://video.example.org/master.m3u8").unwrap();
    for destination in [
        "https://127.1/video",
        "https://[::1]/",
        "https://0x7f000001/",
        "https://[::ffff:10.0.0.1]/",
        "https://169.254.169.254/",
        "https://[fd00::1]/",
        "https://192.168.10.1/",
        "https://100.64.1.1/",
        "https://machine/",
        "https://office.local/",
        "https://a..b/",
        "https://localhost./",
        "https://a.localhost./",
        "http://cdn.example.org/",
        "https://name@cdn.example.org/",
        "file:///tmp/key",
        "https://example.org:0/",
    ] {
        let target = Url::parse(destination).unwrap();
        assert!(!allowed_media_target(&root, &target), "{destination}");
    }
    assert!(allowed_media_target(
        &root,
        &Url::parse("https://cdn.example.org./part.ts").unwrap()
    ));
    assert!(is_hls_playlist(
        "https://media.example.org/MUSIC.M3U8?sig=x",
        None
    ));
    assert!(is_hls_playlist(
        "https://media.example.org/stream",
        Some("audio/x-mpegurl; charset=utf-8")
    ));
    assert!(!is_hls_playlist(
        "https://media.example.org/movie.mp4?type=m3u8",
        None
    ));
}

#[tokio::test]
async fn hls_vod_cache_rewrites_on_hit_and_live_manifests_reload() {
    let upstream = MockUpstream::start(|req| {
        assert!(!req.headers.contains_key("range"));
        let text = match req.path.as_str() {
            "/master.m3u8" => "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1200\nvod.m3u8\n",
            "/vod.m3u8" => "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"key\"\n#EXTINF:3,\np.ts\n#EXT-X-ENDLIST\n",
            "/p.ts" => "piece",
            "/key" => "fixture",
            "/live" => "#EXTM3U\n#EXT-X-PART:DURATION=0.2,URI=\"p.ts\"\n#EXT-X-PRELOAD-HINT:TYPE=PART,URI=\"q.ts\"\n#EXT-X-RENDITION-REPORT:URI=\"alt.m3u8\",LAST-MSN=5\n",
            _ => panic!("unexpected HLS request"),
        };
        Response::new(full(text))
    }).await;
    let proxy = LocalMediaProxyServer::start().await.unwrap();
    let client = local_test_client();
    let cache = proxy.cache();
    let prefix = "episode-1|";
    let lease = cache.acquire_hls_lease(prefix);
    let mut reg = StreamRegistration::new("entry", upstream.url("/master.m3u8"));
    reg.cache_tier = CacheTier::HlsVodSeek;
    reg.seek_cache_enabled = true;
    reg.hls_session_prefix = Some(prefix.into());
    let root = proxy.register_stream(reg.clone());
    let master = client
        .get(&root)
        .send()
        .await
        .unwrap()
        .text()
        .await
        .unwrap();
    assert_eq!(cache.is_hls_session_vod(prefix), None);
    let playlist = master.lines().last().unwrap();
    let vod = client
        .get(playlist)
        .send()
        .await
        .unwrap()
        .text()
        .await
        .unwrap();
    assert_eq!(cache.is_hls_session_vod(prefix), Some(true));
    let segment = vod.lines().find(|line| !line.starts_with('#')).unwrap();
    let key = vod
        .split("URI=\"")
        .nth(1)
        .unwrap()
        .split('"')
        .next()
        .unwrap();
    for _ in 0..2 {
        assert_eq!(
            client
                .get(segment)
                .send()
                .await
                .unwrap()
                .text()
                .await
                .unwrap(),
            "piece"
        );
        assert_eq!(
            client.get(key).send().await.unwrap().text().await.unwrap(),
            "fixture"
        );
    }
    assert_eq!(
        upstream
            .recorded()
            .iter()
            .filter(|r| r.path == "/p.ts")
            .count(),
        1
    );
    assert_eq!(
        upstream
            .recorded()
            .iter()
            .filter(|r| r.path == "/key")
            .count(),
        2
    );
    let partial = client
        .get(playlist)
        .header(RANGE, "bytes=0-6")
        .send()
        .await
        .unwrap();
    assert_eq!(partial.status(), StatusCode::PARTIAL_CONTENT);
    assert_eq!(partial.text().await.unwrap(), "#EXTM3U");
    proxy.register_stream(reg);
    let next = client.get(root).send().await.unwrap().text().await.unwrap();
    let next_playlist = next.lines().last().unwrap();
    assert_ne!(playlist, next_playlist);
    let cached = client
        .get(next_playlist)
        .send()
        .await
        .unwrap()
        .text()
        .await
        .unwrap();
    assert!(!cached.contains(segment));
    let remapped = cached.lines().find(|line| !line.starts_with('#')).unwrap();
    assert_eq!(
        client
            .get(remapped)
            .send()
            .await
            .unwrap()
            .text()
            .await
            .unwrap(),
        "piece"
    );
    assert_eq!(
        upstream
            .recorded()
            .iter()
            .filter(|r| r.path == "/vod.m3u8")
            .count(),
        1
    );
    assert_eq!(
        upstream
            .recorded()
            .iter()
            .filter(|r| r.path == "/p.ts")
            .count(),
        1
    );
    drop(lease);
    assert_eq!(cache.tier_bytes(CacheTier::HlsVodSeek), 0);

    let mut live = StreamRegistration::new("event", upstream.url("/live"));
    live.stream_cache_enabled = true;
    let url = proxy.register_stream(live);
    for _ in 0..2 {
        let response = client.get(&url).send().await.unwrap();
        assert_eq!(
            response.headers()[CONTENT_TYPE],
            "application/vnd.apple.mpegurl"
        );
        let body = response.text().await.unwrap();
        assert_eq!(body.matches("?token=").count(), 3);
        assert!(body.contains(".m3u8?token="));
    }
    assert_eq!(
        upstream
            .recorded()
            .iter()
            .filter(|r| r.path == "/live")
            .count(),
        2
    );
    assert!(cache
        .get(CacheTier::OptionalStream, "event", None)
        .is_none());

    let mut vod = StreamRegistration::new("direct", upstream.url("/vod.m3u8"));
    vod.stream_cache_enabled = true;
    let direct = proxy.register_stream(vod);
    let response = client
        .get(direct)
        .header(RANGE, "bytes=0-6")
        .send()
        .await
        .unwrap();
    assert_eq!(response.status(), StatusCode::PARTIAL_CONTENT);
    assert_eq!(response.text().await.unwrap(), "#EXTM3U");
    let raw = cache
        .get(CacheTier::OptionalStream, "direct", None)
        .unwrap();
    assert!(std::str::from_utf8(&raw.data).unwrap().contains("\np.ts\n"));
    assert!(!std::str::from_utf8(&raw.data)
        .unwrap()
        .contains(proxy.token().as_str()));
}
