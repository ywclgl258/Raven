//! Smoke tests that exercise the real exported C ABI symbols.

use raven_core::contract::{decode_result, Outcome};
use raven_core::wire::Reader;
use raven_core::{put_int, put_text};
use raven_ffi_c::*;

/// Run `raven_run_op` and return `(status, owned bytes)`, always freeing the
/// returned buffer through `raven_bytes_free`.
fn run_op(kind: i32, input: &[u8], argument: i64, limit: i32, ascending: bool) -> (i32, Vec<u8>) {
    let mut out_ptr: *mut u8 = std::ptr::null_mut();
    let mut out_len: usize = 0;
    let status = unsafe {
        raven_run_op(
            kind,
            input.as_ptr(),
            input.len(),
            argument,
            limit,
            u8::from(ascending),
            &mut out_ptr,
            &mut out_len,
        )
    };
    let bytes = take_output(out_ptr, out_len);
    (status, bytes)
}

/// Copy and free a buffer returned through an `out_ptr`/`out_len` pair.
fn take_output(out_ptr: *mut u8, out_len: usize) -> Vec<u8> {
    if out_ptr.is_null() {
        assert_eq!(out_len, 0, "null buffer must report length 0");
        unsafe { raven_bytes_free(std::ptr::null_mut(), 0) };
        Vec::new()
    } else {
        assert!(out_len > 0, "non-null buffer must report a positive length");
        let bytes = unsafe { std::slice::from_raw_parts(out_ptr, out_len) }.to_vec();
        unsafe { raven_bytes_free(out_ptr, out_len) };
        bytes
    }
}

fn hex(text: &str) -> Vec<u8> {
    let digits: Vec<u8> = text
        .bytes()
        .filter(|b| !b.is_ascii_whitespace())
        .map(|b| match b {
            b'0'..=b'9' => b - b'0',
            b'a'..=b'f' => b - b'a' + 10,
            b'A'..=b'F' => b - b'A' + 10,
            _ => panic!("invalid hex digit"),
        })
        .collect();
    let (pairs, remainder) = digits.as_chunks::<2>();
    assert!(remainder.is_empty());
    pairs.iter().map(|pair| (pair[0] << 4) | pair[1]).collect()
}

#[test]
fn abi_version_is_one() {
    assert_eq!(unsafe { raven_abi_version() }, 1);
}

#[test]
fn rejects_null_pointers_and_null_outputs() {
    let mut out_ptr: *mut u8 = std::ptr::null_mut();
    let mut out_len: usize = 0;
    let mut input = vec![0u8; 4];
    let mut frame = vec![0u8; 4];

    // Null input with a non-zero length.
    assert_eq!(
        unsafe {
            raven_run_op(
                760,
                std::ptr::null(),
                input.len(),
                0,
                0,
                0,
                &mut out_ptr,
                &mut out_len,
            )
        },
        RAVEN_INVALID_ARG
    );
    assert!(out_ptr.is_null());
    assert_eq!(out_len, 0);

    // Null output pointers.
    assert_eq!(
        unsafe {
            raven_run_op(
                760,
                input.as_ptr(),
                input.len(),
                0,
                0,
                0,
                std::ptr::null_mut(),
                &mut out_len,
            )
        },
        RAVEN_INVALID_ARG
    );
    assert_eq!(
        unsafe {
            raven_run_op(
                760,
                input.as_ptr(),
                input.len(),
                0,
                0,
                0,
                &mut out_ptr,
                std::ptr::null_mut(),
            )
        },
        RAVEN_INVALID_ARG
    );
    assert_eq!(
        unsafe {
            raven_dispatch_v2(
                frame.as_ptr(),
                frame.len(),
                std::ptr::null_mut(),
                &mut out_len,
            )
        },
        RAVEN_INVALID_ARG
    );
    assert_eq!(
        unsafe { raven_dispatch_v2(std::ptr::null(), frame.len(), &mut out_ptr, &mut out_len) },
        RAVEN_INVALID_ARG
    );
    assert_eq!(
        unsafe { raven_cancel_v2(1, std::ptr::null_mut(), &mut out_len) },
        RAVEN_INVALID_ARG
    );
    assert_eq!(
        unsafe { raven_http_next_v2(0, 0, std::ptr::null_mut(), &mut out_len) },
        RAVEN_INVALID_ARG
    );

    // Empty input with a null pointer is allowed; zero length means empty slice.
    let status = unsafe {
        raven_run_op(
            99999,
            std::ptr::null(),
            0,
            0,
            0,
            0,
            &mut out_ptr,
            &mut out_len,
        )
    };
    assert_eq!(status, RAVEN_EMPTY);
    assert!(out_ptr.is_null());
    assert_eq!(out_len, 0);

    // Freeing null/zero must be a safe no-op.
    unsafe { raven_bytes_free(std::ptr::null_mut(), 0) };
    unsafe { raven_bytes_free(std::ptr::null_mut(), 16) };
    input.clear();
    frame.clear();
}

#[test]
fn op_760_pbkdf2_sha256() {
    let mut input = Vec::new();
    put_int(&mut input, 2);
    put_int(&mut input, 1);
    put_int(&mut input, 32);
    put_int(&mut input, 6);
    input.extend_from_slice(b"passwd");
    put_int(&mut input, 4);
    input.extend_from_slice(b"salt");

    let (status, output) = run_op(760, &input, 0, 0, false);
    assert_eq!(status, RAVEN_OK);
    assert_eq!(i32::from_be_bytes(output[..4].try_into().unwrap()), 32);
    assert_eq!(
        output[4..].to_vec(),
        hex("55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc")
    );
}

#[test]
fn op_770_device_fingerprint() {
    let mut input = Vec::new();
    put_int(&mut input, 1);
    put_text(&mut input, "  abc  ");

    let (status, output) = run_op(770, &input, 0, 0, false);
    assert_eq!(status, RAVEN_OK);
    let mut r = Reader(&output);
    assert_eq!(r.text().unwrap(), "BA78-16BF");
    r.finish().unwrap();
}

#[test]
fn op_742_cast_volume_and_position() {
    let mut volume = Vec::new();
    put_int(&mut volume, 3);
    put_text(
        &mut volume,
        "urn:schemas-upnp-org:service:RenderingControl:1",
    );
    put_int(&mut volume, 150);

    let (status, output) = run_op(742, &volume, 0, 0, false);
    assert_eq!(status, RAVEN_OK);
    let mut r = Reader(&output);
    let xml = r.text().unwrap();
    r.finish().unwrap();
    assert!(xml.contains("<DesiredVolume>100</DesiredVolume>"));
    assert!(
        xml.contains("<u:SetVolume xmlns:u=\"urn:schemas-upnp-org:service:RenderingControl:1\">")
    );

    let mut position = Vec::new();
    put_int(&mut position, 4);
    put_text(
        &mut position,
        "<s:Envelope><RelTime>00:01:02</RelTime></s:Envelope>",
    );

    let (status, output) = run_op(742, &position, 0, 0, false);
    assert_eq!(status, RAVEN_OK);
    let mut r = Reader(&output);
    assert_eq!(r.int().unwrap(), 1);
    assert_eq!(r.long().unwrap(), 62_000);
    r.finish().unwrap();
}

#[test]
fn op_631_is_newer_release_tag() {
    let mut input = Vec::new();
    put_int(&mut input, 0);
    put_text(&mut input, "v1.3.0");
    put_text(&mut input, "1.2.0");

    let (status, output) = run_op(631, &input, 0, 0, false);
    assert_eq!(status, RAVEN_OK);
    assert_eq!(i32::from_be_bytes(output[..4].try_into().unwrap()), 1);
}

#[test]
fn unknown_op_reports_empty() {
    let mut input = vec![1, 2, 3, 4];
    let (status, output) = run_op(99999, &input, 0, 0, false);
    assert_eq!(status, RAVEN_EMPTY);
    assert!(output.is_empty());
    input.clear();
}

#[test]
fn dispatch_v2_invalid_frame_returns_protocol_error_frame() {
    let mut out_ptr: *mut u8 = std::ptr::null_mut();
    let mut out_len: usize = 0;
    let frame = [0u8, 0, 0, 2, 0, 0];

    let status =
        unsafe { raven_dispatch_v2(frame.as_ptr(), frame.len(), &mut out_ptr, &mut out_len) };
    assert_eq!(status, RAVEN_OK);
    assert!(!out_ptr.is_null());
    let bytes = unsafe { std::slice::from_raw_parts(out_ptr, out_len) }.to_vec();
    unsafe { raven_bytes_free(out_ptr, out_len) };

    let (request_id, outcome, payload) = decode_result(&bytes).expect("valid V2 result frame");
    assert_eq!(request_id, -1);
    assert_eq!(outcome, Outcome::ProtocolError);
    assert!(payload.is_empty());
}

#[test]
fn cancel_v2_returns_result_frame() {
    let mut out_ptr: *mut u8 = std::ptr::null_mut();
    let mut out_len: usize = 0;
    let status = unsafe { raven_cancel_v2(424_242, &mut out_ptr, &mut out_len) };
    assert_eq!(status, RAVEN_OK);
    assert!(!out_ptr.is_null());
    let bytes = unsafe { std::slice::from_raw_parts(out_ptr, out_len) }.to_vec();
    unsafe { raven_bytes_free(out_ptr, out_len) };

    let (request_id, outcome, payload) = decode_result(&bytes).expect("valid V2 result frame");
    assert_eq!(request_id, 424_242);
    assert_eq!(outcome, Outcome::Ok);
    assert!(payload.is_empty());
}

#[test]
fn http_open_rejects_invalid_arguments_and_packets() {
    let packet = b"not-a-transport-packet";
    assert_eq!(
        unsafe {
            raven_http_open_v2(
                std::ptr::null(),
                4,
                std::ptr::null(),
                0,
                std::ptr::null(),
                0,
            )
        },
        0
    );
    assert_eq!(
        unsafe {
            raven_http_open_v2(
                packet.as_ptr(),
                packet.len(),
                std::ptr::null(),
                3,
                std::ptr::null(),
                0,
            )
        },
        0
    );
    assert_eq!(
        unsafe {
            raven_http_open_v2(
                packet.as_ptr(),
                packet.len(),
                std::ptr::null(),
                0,
                std::ptr::null(),
                5,
            )
        },
        0
    );
    // Empty packet: parse fails cleanly and reports no handle.
    assert_eq!(
        unsafe {
            raven_http_open_v2(
                std::ptr::null(),
                0,
                std::ptr::null(),
                0,
                std::ptr::null(),
                0,
            )
        },
        0
    );
    // Malformed packet.
    assert_eq!(
        unsafe {
            raven_http_open_v2(
                packet.as_ptr(),
                packet.len(),
                std::ptr::null(),
                0,
                std::ptr::null(),
                0,
            )
        },
        0
    );
    // Invalid trust roots are rejected before any network work starts.
    assert_eq!(
        unsafe {
            raven_http_open_v2(
                std::ptr::null(),
                0,
                b"bad-der".as_ptr(),
                7,
                std::ptr::null(),
                0,
            )
        },
        0
    );
}

#[test]
fn http_next_close_and_evict_are_clean() {
    let mut out_ptr: *mut u8 = std::ptr::null_mut();
    let mut out_len: usize = 0;

    // Unknown handle yields no event and leaves outputs empty.
    let status = unsafe { raven_http_next_v2(0, 0, &mut out_ptr, &mut out_len) };
    assert_eq!(status, RAVEN_EMPTY);
    assert!(out_ptr.is_null());
    assert_eq!(out_len, 0);

    let status = unsafe { raven_http_next_v2(999_999, 0, &mut out_ptr, &mut out_len) };
    assert_eq!(status, RAVEN_EMPTY);
    assert!(out_ptr.is_null());
    assert_eq!(out_len, 0);

    unsafe { raven_http_close_v2(0) };
    unsafe { raven_http_close_v2(-5) };
    unsafe { raven_http_close_v2(999_999) };
    unsafe { raven_http_evict_v2() };
}

#[test]
fn lansync_loopback_releases_listener_and_rejects_stale_handles() {
    let mut start = Vec::new();
    for value in [0i32, 1, 8, 12000] {
        start.extend(value.to_be_bytes());
    }
    let (code, reply) = run_op(800, &start, 0, 0, false);
    assert_eq!(code, RAVEN_OK);
    assert_eq!(reply.len(), 12);
    assert_eq!(&reply[..4], &[0; 4]);
    let port = i32::from_be_bytes(reply[8..12].try_into().unwrap()) as u16;
    assert!(port >= 1024);
    let handle = &reply[4..8];
    assert_eq!(run_op(801, handle, 0, 0, false).1, [0; 4]);
    assert_ne!(run_op(803, handle, 0, 0, false).1, [0; 4]);
    let _new_listener = std::net::TcpListener::bind(("127.0.0.1", port)).unwrap();
}

#[test]
fn typed_lan_transport_uses_no_numbered_operations() {
    let mut listener = 0;
    let mut port = 0;
    let mut peer = 0;
    let mut ip = 0;
    let mut client = 0;
    let mut kind = 0;
    let mut payload = std::ptr::null_mut();
    let mut size = 0;
    unsafe {
        assert_eq!(
            raven_lansync_start(0, 1, 8, 12000, &mut listener, &mut port),
            RAVEN_OK
        );
        assert_eq!(
            raven_lansync_connect(0x7f000001, port, 1, &mut client),
            RAVEN_OK
        );
        assert_eq!(
            raven_lansync_poll_event(listener, &mut peer, &mut ip),
            RAVEN_OK
        );
        assert_eq!(ip, 0x7f000001);
        assert_eq!(
            raven_lansync_send(client, 1, std::ptr::null(), 4),
            RAVEN_INVALID_ARG
        );
        assert_eq!(raven_lansync_send(client, 1, b"ping".as_ptr(), 4), RAVEN_OK);
        assert_eq!(
            raven_lansync_receive(peer, 4, &mut kind, &mut payload, &mut size),
            RAVEN_OK
        );
        assert_eq!(kind, 1);
        assert_eq!(std::slice::from_raw_parts(payload, size), b"ping");
        raven_bytes_free(payload, size);
        assert_eq!(raven_lansync_stop(listener), RAVEN_OK);
        assert_eq!(raven_lansync_stop(client), RAVEN_OK);
        let beacon = br#"{"version":2,"deviceId":"test","deviceName":"test","tcpPort":23567}"#;
        assert_eq!(
            raven_lansync_discovery_start(
                1,
                beacon.as_ptr(),
                beacon.len(),
                &mut listener,
                &mut port
            ),
            RAVEN_OK
        );
        assert_eq!(
            raven_lansync_discover(listener, 0, std::ptr::null(), 0, &mut payload, &mut size),
            2
        );
        assert!(payload.is_null());
        assert_eq!(size, 0);
        assert_eq!(raven_lansync_discovery_stop(listener), RAVEN_OK);
    }
}
