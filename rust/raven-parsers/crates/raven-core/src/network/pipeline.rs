//! In-Rust fetch-and-parse pipeline (op 635): streams one V2 transport response body,
//! assembles the parser input frame and runs `run_operation` before returning to the
//! host. Successful parsing never copies the raw HTML/JSON into the JVM. When
//! resuming an already-open public stream, rejected bodies go to the normal
//! response handler without replaying a request.
use super::https::{self, Event, Failure};
use super::stream_file::{
    failure_code, failure_frame, failure_message, FAILURE_CANCELLED, FAILURE_LIMIT, FAILURE_SETUP,
};
use super::transport_v2;
use crate::wire::Reader;
use crate::{put_int, put_text, MAX_BYTES};

const DEFAULT_WAIT_MS: i32 = 250;
const MAX_WAIT_MS: i32 = 5_000;
const BODY_RAW: i32 = 0;
const BODY_LENGTH_PREFIXED: i32 = 1;

fn challenge_header(headers: &[u8]) -> bool {
    let mut reader = Reader(headers);
    while !reader.0.is_empty() {
        let (Some(key), Some(value)) = (reader.bytes(), reader.bytes()) else {
            return true;
        };
        if key.eq_ignore_ascii_case(b"cf-mitigated") && value.eq_ignore_ascii_case(b"challenge") {
            return true;
        }
    }
    false
}

// The host still needs these bodies for base URL resolution, listing checks,
// or its per-site document size error. Never repeat the original exchange.
fn needs_document(op: i32, body: &[u8]) -> bool {
    match op {
        135 | 136 | 172..=175 | 199 => body.windows(5).any(|v| v.eq_ignore_ascii_case(b"<base")),
        151 => std::str::from_utf8(body).is_ok_and(|html| {
            html.contains("recombee.SearchItems") || html.contains("videoSearchRecommend")
        }),
        152 => !std::str::from_utf8(body).is_ok_and(|html| {
            html.contains("class=\"thumb")
                || html.contains("list-videos")
                || html.contains("empty-content")
        }),
        372 | 395 | 396 => body.is_empty() || body.len() > (4 << 20),
        _ => false,
    }
}

fn menu_has_cards(mut frame: Reader<'_>) -> Option<bool> {
    frame.int()?; // total pages
    for _ in 0..frame.count()? {
        frame.text()?;
    }
    Some(!frame.0.is_empty())
}

// On a chapter with no images, the host checks payment notices against its
// same-origin policy using the original document.
fn chapter_has_images(mut frame: Reader<'_>) -> Option<bool> {
    frame.text()?;
    if frame.int()? == 1 {
        frame.text()?;
    }
    frame.int()?;
    frame.text()?;
    Some(!frame.0.is_empty())
}

/// Releases the transport stream on every exit path, including early non-2xx returns.
struct StreamGuard(u64);

impl Drop for StreamGuard {
    fn drop(&mut self) {
        https::close_stream(self.0);
    }
}

fn put_bytes(out: &mut Vec<u8>, bytes: &[u8]) {
    put_int(out, bytes.len() as i32);
    out.extend_from_slice(bytes);
}

fn success_frame(
    status: i32,
    h2: bool,
    peer: &str,
    headers: &[u8],
    parsed: Option<&[u8]>,
) -> Vec<u8> {
    let mut out = Vec::new();
    put_int(&mut out, 1);
    put_int(&mut out, status);
    put_int(&mut out, i32::from(h2));
    put_text(&mut out, peer);
    put_bytes(&mut out, headers);
    put_int(&mut out, i32::from(parsed.is_some()));
    put_bytes(&mut out, parsed.unwrap_or(&[]));
    out
}

pub(super) fn run(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let transport_packet = r.bytes()?;
    let roots_der = r.bytes()?;
    let req_body = r.bytes()?;
    execute(transport_packet, roots_der, req_body, r, None)
}

pub(super) fn execute(
    transport_packet: &[u8],
    roots_der: &[u8],
    req_body: &[u8],
    mut r: Reader<'_>,
    probe: Option<&mut super::host_router::Probe>,
) -> Option<Vec<u8>> {
    let wait_raw = r.int()?;
    let max_body_raw = r.long()?;
    let parse_op = r.int()?;
    let body_mode = r.int()?;
    let parse_prefix = r.bytes()?;
    let parse_suffix = r.bytes()?;
    let parse_argument = r.long()?;
    let parse_limit = r.int()?;
    let parse_ascending = r.int()?;
    // Android can supply a stream ID after handling redirects, cookies, cache
    // and status. The original packet format still opens a standalone request.
    let opened = if r.0.is_empty() {
        None
    } else {
        let id = u64::try_from(r.long()?).ok()?;
        if id == 0 || !transport_packet.is_empty() || !roots_der.is_empty() || !req_body.is_empty()
        {
            return None;
        }
        Some(id)
    };
    r.finish()?;

    // Only pure site parsers may consume untrusted network input.
    if !matches!(parse_op, 1..=4 | 30..=33 | 35..=39 | 44..=46 | 100..=399 | 420..=429) {
        return Some(failure_frame(FAILURE_SETUP, "Unsupported parse operation"));
    }
    if !matches!(body_mode, BODY_RAW | BODY_LENGTH_PREFIXED) {
        return Some(failure_frame(FAILURE_SETUP, "Unsupported body mode"));
    }
    if !matches!(parse_ascending, 0 | 1) {
        return Some(failure_frame(FAILURE_SETUP, "Invalid ascending flag"));
    }
    let wait_ms = if wait_raw <= 0 {
        DEFAULT_WAIT_MS
    } else {
        wait_raw.min(MAX_WAIT_MS)
    };
    let max_body = if max_body_raw <= 0 {
        MAX_BYTES
    } else {
        usize::try_from(max_body_raw)
            .unwrap_or(MAX_BYTES)
            .clamp(1, MAX_BYTES)
    };

    let cancelled = || probe.as_ref().is_some_and(|call| call.cancelled());
    if cancelled() {
        return Some(failure_frame(FAILURE_CANCELLED, "Probe cancelled"));
    }
    let handle = if let Some(handle) = opened {
        handle
    } else {
        match transport_v2::open_transport(transport_packet, roots_der, req_body.to_vec()) {
            Ok(0) => return Some(failure_frame(FAILURE_SETUP, "Transport packet rejected")),
            Ok(handle) => handle,
            Err(failure) => {
                return Some(failure_frame(
                    failure_code(failure),
                    failure_message(failure),
                ));
            }
        }
    };
    let _guard = StreamGuard(handle);

    let prefix_len = parse_prefix.len();
    let length_bytes = if body_mode == BODY_LENGTH_PREFIXED {
        4usize
    } else {
        0usize
    };
    let Some(base_len) = prefix_len
        .checked_add(length_bytes)
        .and_then(|n| n.checked_add(parse_suffix.len()))
        .filter(|&n| n <= MAX_BYTES)
    else {
        return Some(failure_frame(
            FAILURE_LIMIT,
            "Parser input exceeded size limit",
        ));
    };

    let mut status = if opened.is_some() { 200u16 } else { 0u16 };
    let mut h2 = false;
    let mut peer = String::new();
    let mut headers = Vec::new();
    let mut parse_input = Vec::new();
    let mut header_written = false;
    let mut body_len = 0usize;
    let wait = u64::try_from(wait_ms).unwrap_or(DEFAULT_WAIT_MS as u64);
    let wait = if probe.is_some() { wait.min(50) } else { wait };
    loop {
        if cancelled() {
            return Some(failure_frame(FAILURE_CANCELLED, "Probe cancelled"));
        }
        match https::next_event(handle, wait) {
            None => {
                return Some(failure_frame(
                    FAILURE_CANCELLED,
                    "Stream closed or cancelled",
                ));
            }
            Some(Event::Pending) => continue,
            Some(Event::HeadV2 {
                code,
                h2: is_h2,
                peer: remote,
                headers: raw,
            }) => {
                status = code;
                h2 = is_h2;
                peer = remote;
                headers = raw;
                if probe.is_none() && !(200..=299).contains(&code) {
                    return Some(success_frame(i32::from(code), h2, &peer, &headers, None));
                }
            }
            Some(Event::Head {
                code,
                h2: is_h2,
                headers: raw,
            }) => {
                status = code;
                h2 = is_h2;
                headers = raw;
                if probe.is_none() && !(200..=299).contains(&code) {
                    return Some(success_frame(i32::from(code), h2, &peer, &headers, None));
                }
            }
            Some(Event::Chunk(bytes)) => {
                let Some(next_body) = body_len.checked_add(bytes.len()).filter(|&n| n <= max_body)
                else {
                    return Some(failure_frame(
                        failure_code(Failure::Limit),
                        failure_message(Failure::Limit),
                    ));
                };
                if !base_len
                    .checked_add(next_body)
                    .is_some_and(|n| n <= MAX_BYTES)
                {
                    return Some(failure_frame(
                        FAILURE_LIMIT,
                        "Parser input exceeded size limit",
                    ));
                }
                if !header_written {
                    parse_input.reserve(prefix_len + length_bytes + bytes.len());
                    parse_input.extend_from_slice(parse_prefix);
                    if body_mode == BODY_LENGTH_PREFIXED {
                        parse_input.extend_from_slice(&0i32.to_be_bytes());
                    }
                    header_written = true;
                }
                body_len = next_body;
                parse_input.extend_from_slice(&bytes);
            }
            Some(Event::Failed(failure)) => {
                // Never switch hosts after a possibly throttled or challenged
                // response whose body was interrupted.
                if let Some(call) = probe {
                    call.interrupted_body = status != 0;
                    // Preserve the host's 429 cooldown even when the error page was truncated.
                    if status == 429 {
                        let mut result =
                            success_frame(i32::from(status), h2, &peer, &headers, None);
                        put_bytes(&mut result, &[]);
                        return Some(result);
                    }
                }
                return Some(failure_frame(
                    failure_code(failure),
                    failure_message(failure),
                ));
            }
            Some(Event::Done) => break,
        }
    }

    if !header_written {
        parse_input.reserve(base_len);
        parse_input.extend_from_slice(parse_prefix);
        if body_mode == BODY_LENGTH_PREFIXED {
            parse_input.extend_from_slice(&0i32.to_be_bytes());
        }
    }
    if body_mode == BODY_LENGTH_PREFIXED {
        parse_input[prefix_len..prefix_len + 4].copy_from_slice(&(body_len as i32).to_be_bytes());
    }
    parse_input.extend_from_slice(parse_suffix);

    let start = prefix_len + length_bytes;
    let body = start..start + body_len;
    let keep_body = opened.is_some() || probe.is_some();
    let blocked = !(200..=299).contains(&status)
        || challenge_header(&headers)
        || (keep_body && needs_document(parse_op, &parse_input[body.clone()]))
        || std::str::from_utf8(&parse_input[body.clone()]).is_ok_and(super::response::blocked);
    let parsed = if blocked {
        None
    } else {
        crate::run_operation(
            parse_op,
            &mut parse_input,
            parse_argument,
            parse_limit,
            parse_ascending != 0,
        )
    };
    // Some site protocols distinguish "no projection" from an empty list
    // with an explicit sentinel. Their original validator needs the JSON.
    let parsed = parsed.filter(|frame| {
        !keep_body
            || match parse_op {
                2 | 3 | 30 | 33 | 44 | 46 | 176 => frame.as_slice() != 0_i32.to_be_bytes(),
                175 => menu_has_cards(Reader(frame)) == Some(true),
                138 | 144..=146 | 177 | 324 | 351 | 352 | 354..=356 | 368 | 385 => {
                    !frame.is_empty()
                }
                395 => chapter_has_images(Reader(frame)) == Some(true),
                _ => true,
            }
    });
    let mut result = success_frame(i32::from(status), h2, &peer, &headers, parsed.as_deref());
    if keep_body && parsed.is_none() {
        put_bytes(&mut result, &parse_input[body]);
    }
    Some(result)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::put_int;
    use std::io::{Read, Write};
    use std::net::{SocketAddr, TcpListener, TcpStream};

    const BASE: &str = "https://photos.example/archive/";
    const FEED: [&str; 4] = ["div.changed", "h2 a", "img.cover", "a.next"];

    enum Outcome {
        Ok {
            status: i32,
            h2: bool,
            peer: String,
            headers: Vec<u8>,
            parsed: Option<Vec<u8>>,
        },
        Failed {
            code: i32,
            message: String,
        },
    }

    fn push_bytes(out: &mut Vec<u8>, bytes: &[u8]) {
        put_int(out, bytes.len() as i32);
        out.extend_from_slice(bytes);
    }

    #[allow(clippy::too_many_arguments)]
    fn pipeline_input(
        transport_packet: &[u8],
        max_body_bytes: i64,
        parse_op: i32,
        body_mode: i32,
        prefix: &[u8],
        suffix: &[u8],
    ) -> Vec<u8> {
        let mut out = Vec::new();
        push_bytes(&mut out, transport_packet);
        push_bytes(&mut out, &[]);
        push_bytes(&mut out, &[]);
        put_int(&mut out, 250);
        out.extend_from_slice(&max_body_bytes.to_be_bytes());
        put_int(&mut out, parse_op);
        put_int(&mut out, body_mode);
        push_bytes(&mut out, prefix);
        push_bytes(&mut out, suffix);
        out.extend_from_slice(&0i64.to_be_bytes());
        put_int(&mut out, 0);
        put_int(&mut out, 0);
        out
    }

    fn decode(frame: &[u8]) -> Outcome {
        let mut r = Reader(frame);
        let ok = r.int().unwrap();
        let outcome = if ok == 1 {
            let status = r.int().unwrap();
            let h2 = r.int().unwrap() == 1;
            let peer = r.text().unwrap().to_owned();
            let headers = r.bytes().unwrap().to_vec();
            let present = r.int().unwrap();
            let parsed = r.bytes().unwrap().to_vec();
            assert!((0..=1).contains(&present));
            assert_eq!(present == 1, !parsed.is_empty());
            Outcome::Ok {
                status,
                h2,
                peer,
                headers,
                parsed: (present == 1).then_some(parsed),
            }
        } else {
            assert_eq!(ok, 0);
            Outcome::Failed {
                code: r.int().unwrap(),
                message: r.text().unwrap().to_owned(),
            }
        };
        assert_eq!(r.finish(), Some(()));
        outcome
    }

    fn run_pipeline(input: &[u8]) -> Outcome {
        decode(&run(Reader(input)).unwrap())
    }

    fn read_request_head(socket: &mut TcpStream) {
        let mut head = Vec::new();
        let mut byte = [0u8; 1];
        while !head.ends_with(b"\r\n\r\n") {
            match socket.read(&mut byte) {
                Ok(0) | Err(_) => break,
                Ok(_) => head.push(byte[0]),
            }
        }
        assert!(
            head.starts_with(b"GET "),
            "unexpected request head: {}",
            String::from_utf8_lossy(&head)
        );
    }

    fn serve_once<F>(handler: F) -> SocketAddr
    where
        F: FnOnce(TcpStream) + Send + 'static,
    {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let address = listener.local_addr().unwrap();
        std::thread::spawn(move || {
            let (mut socket, _) = listener.accept().unwrap();
            read_request_head(&mut socket);
            handler(socket);
        });
        address
    }

    fn loopback_packet(url: &str) -> Vec<u8> {
        let mut buf = Vec::new();
        put_int(&mut buf, 4);
        put_text(&mut buf, url);
        put_text(&mut buf, "GET");
        for n in [1000, 5000, 0, 0, 0] {
            put_int(&mut buf, n);
        }
        buf.extend_from_slice(&transport_v2::current_generation_v2().to_be_bytes());
        buf.extend_from_slice(&0i64.to_be_bytes());
        put_int(&mut buf, 0);
        put_text(&mut buf, "");
        put_int(&mut buf, 1);
        put_text(&mut buf, "127.0.0.1");
        put_int(&mut buf, 0);
        put_int(&mut buf, 0);
        buf
    }

    fn feed_prefix(base: &str) -> Vec<u8> {
        let mut prefix = Vec::new();
        put_int(&mut prefix, 0);
        put_text(&mut prefix, base);
        prefix
    }

    fn feed_suffix() -> Vec<u8> {
        let mut suffix = Vec::new();
        for field in FEED {
            put_text(&mut suffix, field);
        }
        suffix
    }

    #[test]
    fn fetches_html_and_parses_rules_feed_in_one_call() {
        let html = r#"<div class=changed><h2><a href="../1.html">One &amp; <b>Two</b></a></h2>
            <img class=cover data-src="covers/a.jpg" src="placeholder"></div>
            <a class=next href="page/2"></a>"#
            .as_bytes()
            .to_vec();
        let html_len = html.len();
        let address = serve_once(move |mut socket| {
            let head = format!(
                "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: {}\r\nX-Pipeline: yes\r\nConnection: close\r\n\r\n",
                html_len
            );
            let _ = socket.write_all(head.as_bytes());
            let _ = socket.write_all(&html);
        });
        let packet = loopback_packet(&format!("http://{address}/feed"));
        let input = pipeline_input(
            &packet,
            -1,
            264,
            BODY_LENGTH_PREFIXED,
            &feed_prefix(BASE),
            &feed_suffix(),
        );
        match run_pipeline(&input) {
            Outcome::Ok {
                status,
                h2,
                peer,
                headers,
                parsed,
            } => {
                assert_eq!(status, 200);
                assert!(!h2);
                assert!(peer.starts_with("127.0.0.1:"), "peer={peer}");
                let header_text = String::from_utf8_lossy(&headers);
                assert!(header_text.contains("x-pipeline"), "headers={header_text}");
                let parsed = parsed.expect("parser result missing");
                let mut r = Reader(&parsed);
                assert_eq!(r.int(), Some(1));
                assert_eq!(r.text(), Some("https://photos.example/1.html"));
                assert_eq!(r.text(), Some("One & Two"));
                assert_eq!(
                    r.text(),
                    Some("https://photos.example/archive/covers/a.jpg")
                );
                assert_eq!(
                    r.strings().unwrap(),
                    ["https://photos.example/archive/page/2"]
                );
                r.finish().unwrap();
            }
            Outcome::Failed { code, message } => {
                panic!("expected success, got failure {code}: {message}")
            }
        }
    }

    #[test]
    fn missing_projections_require_the_original_body() {
        for (op, payload) in [
            (30, b"invalid".as_slice()),
            (46, b"invalid"),
            (138, "<title>系统安全验证</title>".as_bytes()),
            (151, b"<script>recombee.SearchItems</script>"),
            (152, b"<article>unavailable</article>"),
            (175, br#"<div class="page-content"><p>No results</p></div><ul class="pagination"><li><a class="page-link" href="/page/2">2</a></li></ul>"#),
            (176, br#"{"code":4001}"#),
            (177, b"invalid"),
            (324, b"invalid"),
            (352, br#"{"code":500}"#),
            (355, br#"{"code":500}"#),
            (356, br#"{"code":500}"#),
            (368, br#"{"blocked":true}"#),
        ] {
            let address = serve_once(move |mut socket| {
                write!(
                    socket,
                    "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                    payload.len()
                )
                .unwrap();
                socket.write_all(payload).unwrap();
            });
            let packet = loopback_packet(&format!("http://{address}/page"));
            let id = transport_v2::open_transport(&packet, &[], vec![]).unwrap();
            assert!(matches!(
                https::next_event(id, 5000),
                Some(Event::HeadV2 { code: 200, .. })
            ));
            let mut input = pipeline_input(&[], -1, op, BODY_RAW, &[], &[]);
            input.extend(id.to_be_bytes());
            let result = run(Reader(&input)).unwrap();
            assert!(result.ends_with(payload));
        }
    }

    #[test]
    fn documents_for_host_validation_are_not_discarded() {
        for op in [135, 136, 172, 173, 174, 175, 199] {
            assert!(needs_document(op, b"<BaSe href='/gallery/'>"));
            assert!(!needs_document(op, b"<a href='new'>"));
        }
        assert!(needs_document(151, b"videoSearchRecommend"));
        assert!(!needs_document(152, br#"<div class="thumb item">"#));
        let mut menu = Vec::new();
        put_int(&mut menu, -1);
        put_int(&mut menu, 1);
        put_text(&mut menu, "?page=2");
        assert_eq!(menu_has_cards(Reader(&menu)), Some(false));
        put_text(&mut menu, "/card");
        assert_eq!(menu_has_cards(Reader(&menu)), Some(true));
        let mut chapter = Vec::new();
        put_text(&mut chapter, "sample");
        put_int(&mut chapter, 1);
        put_text(&mut chapter, "12345");
        put_int(&mut chapter, 1);
        put_text(&mut chapter, "1");
        assert_eq!(chapter_has_images(Reader(&chapter)), Some(false));
        put_text(&mut chapter, "/image");
        assert_eq!(chapter_has_images(Reader(&chapter)), Some(true));
    }

    #[test]
    fn resumed_stream_reuses_a_rejected_body_without_parser_prefix() {
        let html = "Just a moment";
        let address = serve_once(move |mut socket| {
            write!(
                socket,
                "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{html}",
                html.len()
            )
            .unwrap();
        });
        let packet = loopback_packet(&format!("http://{address}/page"));
        let id = transport_v2::open_transport(&packet, &[], vec![]).unwrap();
        assert!(matches!(
            https::next_event(id, 5000),
            Some(Event::HeadV2 { code: 200, .. })
        ));
        let mut input = pipeline_input(
            &[],
            -1,
            264,
            BODY_LENGTH_PREFIXED,
            &feed_prefix(BASE),
            &feed_suffix(),
        );
        input.extend(id.to_be_bytes());
        let result = run(Reader(&input)).unwrap();
        let mut reader = Reader(&result);
        assert_eq!(reader.int(), Some(1));
        assert_eq!(reader.int(), Some(200));
        assert_eq!(reader.int(), Some(0));
        assert_eq!(reader.text(), Some(""));
        assert_eq!(reader.text(), Some(""));
        assert_eq!(reader.int(), Some(0));
        assert_eq!(reader.text(), Some(""));
        assert_eq!(reader.text(), Some(html));
        reader.finish().unwrap();
        assert!(https::next_event(id, 1).is_none());
    }

    #[test]
    fn interstitial_or_rate_limit_never_reaches_parser() {
        for (extra, html) in [
            ("cf-mitigated: challenge\r\n", "<div>ok</div>"),
            ("", "<title>Just a moment...</title>"),
            ("", "TOO MANY REQUESTS"),
        ] {
            let address = serve_once(move |mut socket| {
                write!(socket, "HTTP/1.1 200 OK\r\n{extra}Content-Length: {}\r\nConnection: close\r\n\r\n{html}", html.len()).unwrap();
            });
            let packet = loopback_packet(&format!("http://{address}/interstitial"));
            let input = pipeline_input(
                &packet,
                -1,
                264,
                BODY_LENGTH_PREFIXED,
                &feed_prefix(BASE),
                &feed_suffix(),
            );
            assert!(matches!(
                run_pipeline(&input),
                Outcome::Ok {
                    status: 200,
                    parsed: None,
                    ..
                }
            ));
        }
    }

    #[test]
    fn non_success_status_returns_headers_without_parsing() {
        let address = serve_once(|mut socket| {
            let _ = socket.write_all(
                b"HTTP/1.1 404 Not Found\r\nContent-Length: 5\r\nX-Missing: yes\r\nConnection: close\r\n\r\nnope!",
            );
        });
        let packet = loopback_packet(&format!("http://{address}/missing"));
        let input = pipeline_input(&packet, -1, 264, BODY_RAW, &[], &[]);
        match run_pipeline(&input) {
            Outcome::Ok {
                status,
                peer,
                headers,
                parsed,
                ..
            } => {
                assert_eq!(status, 404);
                assert!(peer.starts_with("127.0.0.1:"), "peer={peer}");
                let header_text = String::from_utf8_lossy(&headers);
                assert!(header_text.contains("x-missing"), "headers={header_text}");
                assert!(parsed.is_none());
            }
            Outcome::Failed { code, message } => {
                panic!("expected non-2xx success frame, got failure {code}: {message}")
            }
        }
    }

    #[test]
    fn response_body_over_limit_fails_with_limit() {
        let address = serve_once(|mut socket| {
            let body = vec![7u8; 4096];
            let head = format!(
                "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                body.len()
            );
            let _ = socket.write_all(head.as_bytes());
            let _ = socket.write_all(&body);
        });
        let packet = loopback_packet(&format!("http://{address}/large"));
        let input = pipeline_input(&packet, 1024, 264, BODY_RAW, &[], &[]);
        match run_pipeline(&input) {
            Outcome::Failed { code, message } => {
                assert_eq!(code, FAILURE_LIMIT);
                assert!(message.contains("size limit"), "message={message}");
            }
            Outcome::Ok { status, .. } => panic!("expected limit failure, got status {status}"),
        }
    }

    #[test]
    fn recursive_parse_operations_are_rejected() {
        for parse_op in [635, 630, 500, 740, 761, -1] {
            let input = pipeline_input(&[], -1, parse_op, BODY_RAW, &[], &[]);
            match run_pipeline(&input) {
                Outcome::Failed { code, message } => {
                    assert_eq!(code, FAILURE_SETUP);
                    assert!(
                        message.contains("Unsupported parse operation"),
                        "message={message}"
                    );
                }
                Outcome::Ok { status, .. } => {
                    panic!("expected rejection for op {parse_op}, got status {status}")
                }
            }
        }
    }
}
