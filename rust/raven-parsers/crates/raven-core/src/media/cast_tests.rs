use crate::{put_text, run_operation, wire::Reader};
use std::{
    io::{Read, Write},
    net::{SocketAddr, TcpStream},
    time::Duration,
};

fn op(kind: i32, mut data: Vec<u8>) -> Option<Vec<u8>> {
    run_operation(kind, &mut data, 0, 0, false)
}

fn strings(values: &[&str]) -> Vec<u8> {
    let mut packet = Vec::new();
    for item in values {
        put_text(&mut packet, item);
    }
    packet
}

#[test]
fn discovery_pins_location_and_control_to_the_sender() {
    let location = "http://192.168.1.2:8000/description.xml";
    let raw = format!("HTTP/1.1 200 OK\r\nLocation: {location}\r\n\r\n");
    assert!(op(829, strings(&[&raw, "192.168.1.2"])).is_some());
    assert!(op(829, strings(&[&raw, "192.168.1.3"])).is_none());
    for bad in [
        "http://192.168.1.3/d",
        "http://127.0.0.1/",
        "http://user@192.168.1.2/",
        "http://192.168.1.2:0/",
        "file:///tmp",
        "http://0xc0a80102/",
    ] {
        assert!(op(829, strings(&[&raw.replace(location, bad), "192.168.1.2"])).is_none());
    }
    let xml = concat!(
        "<root><device><friendlyName>Living &amp; TV</friendlyName><service>",
        "<serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>",
        "<controlURL>/control</controlURL></service></device></root>"
    );
    let reply = op(830, strings(&[xml, location])).unwrap();
    let mut r = Reader(&reply);
    assert_eq!(r.text(), Some("http://192.168.1.2:8000/control"));
    assert_eq!(r.text(), Some("Living & TV"));
    for bad in [
        "http://192.168.1.3/x",
        "http://user@192.168.1.2/x",
        "https://example.org/x",
        "//127.0.0.1/x",
        "file:///tmp",
    ] {
        assert!(op(
            830,
            strings(&[&xml.replace("/control<", &format!("{bad}<")), location])
        )
        .is_none());
    }
    assert!(op(830, strings(&[&format!("<!DOCTYPE root>{xml}"), location])).is_none());
}

fn start(file: &str, renderer: &str) -> (i64, SocketAddr, String) {
    let mut input = strings(&["127.0.0.1", renderer, "fixture.mp4", file, "video/mp4"]);
    crate::put_int(&mut input, 0);
    let result = op(820, input).unwrap();
    let mut r = Reader(&result);
    let id = r.long().unwrap();
    let url = reqwest::Url::parse(r.text().unwrap()).unwrap();
    (
        id,
        url.socket_addrs(|| None).unwrap()[0],
        url.path().to_owned(),
    )
}

fn get(addr: SocketAddr, path: &str, range: &str) -> String {
    let mut stream = TcpStream::connect(addr).unwrap();
    stream
        .set_read_timeout(Some(Duration::from_secs(2)))
        .unwrap();
    write!(stream, "GET {path} HTTP/1.1\r\nRange: {range}\r\n\r\n").unwrap();
    let mut response = String::new();
    stream.read_to_string(&mut response).unwrap();
    response
}

#[test]
fn rejects_wildcards_and_mixed_loopback_lan_sessions_before_binding() {
    for (bind, peer) in [
        ("0.0.0.0", "10.0.0.2"),
        ("127.0.0.1", "10.0.0.2"),
        ("10.0.0.2", "127.0.0.1"),
        ("127.0.0.1", "203.0.113.1"),
    ] {
        let mut input = strings(&[bind, peer, "fixture.mp4", "", "video/mp4"]);
        crate::put_int(&mut input, 0);
        assert!(op(820, input).is_none());
    }
}

#[test]
fn file_range_token_source_and_teardown() {
    let file = std::env::temp_dir().join(format!("raven-cast-{}.mp4", std::process::id()));
    std::fs::write(&file, b"0123456789").unwrap();
    let (id, addr, path) = start(file.to_str().unwrap(), "127.0.0.1");
    let token = path.split('/').nth(2).unwrap();
    assert_eq!(token.len(), 32);
    assert!(get(addr, &path.replace(token, "bad"), "").starts_with("HTTP/1.1 403"));
    assert!(get(addr, &path, "bytes=2-4").ends_with("\r\n\r\n234"));
    assert!(get(addr, &path, "bytes=9-").contains("Content-Range: bytes 9-9/10"));
    assert!(get(addr, &path, "bytes=-3").ends_with("\r\n\r\n789"));
    assert!(get(addr, &path, "bytes=10-").starts_with("HTTP/1.1 416"));
    let _pending = TcpStream::connect(addr).unwrap();
    op(821, id.to_be_bytes().to_vec()).unwrap();
    assert!(TcpStream::connect_timeout(&addr, Duration::from_millis(100)).is_err());
    let (id, addr, path) = start(file.to_str().unwrap(), "127.0.0.2");
    assert!(get(addr, &path, "").starts_with("HTTP/1.1 403"));
    op(821, id.to_be_bytes().to_vec()).unwrap();
    std::fs::remove_file(file).unwrap();
}
