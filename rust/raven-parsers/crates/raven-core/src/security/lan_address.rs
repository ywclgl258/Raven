//! LAN IPv4 validation and manual endpoint parsing (op 781).
use crate::{
    put_int, put_text,
    wire::{flag, Reader},
};

fn is_allowed_lan_ipv4(host: &str, allow_loopback: bool) -> bool {
    let normalized = host.trim();
    let parts: Vec<&str> = normalized.split('.').collect();
    if parts.len() != 4 {
        return false;
    }
    let mut octets = [0u16; 4];
    for (idx, part) in parts.iter().enumerate() {
        if !(1..=3).contains(&part.len()) || !part.bytes().all(|b| b.is_ascii_digit()) {
            return false;
        }
        if part.len() > 1 && part.starts_with('0') {
            return false;
        }
        let Ok(value) = part.parse::<u16>() else {
            return false;
        };
        if value > 255 {
            return false;
        }
        octets[idx] = value;
    }
    if allow_loopback && normalized == "127.0.0.1" {
        return true;
    }
    let a = octets[0];
    let b = octets[1];
    a == 10 || (a == 172 && (16..=31).contains(&b)) || (a == 192 && b == 168)
}

fn parse_manual_endpoint(
    raw: &str,
    default_port: i32,
    allow_loopback: bool,
) -> Option<(String, i32)> {
    let trimmed = raw.trim();
    if trimmed.is_empty() || trimmed.contains("://") || trimmed.chars().any(char::is_whitespace) {
        return None;
    }
    let (host, port) = match trimmed.find(':') {
        None => (trimmed, default_port),
        Some(colon_index) => {
            if trimmed[colon_index + 1..].contains(':') {
                return None;
            }
            let host = trimmed[..colon_index].trim();
            let parsed_port = trimmed[colon_index + 1..].trim().parse::<i32>().ok()?;
            if !(1024..=65535).contains(&parsed_port) {
                return None;
            }
            (host, parsed_port)
        }
    };
    if !is_allowed_lan_ipv4(host, allow_loopback) {
        return None;
    }
    Some((host.to_owned(), port))
}

pub(super) fn run(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let mut out = Vec::new();
    match r.text()? {
        "IS_LAN_IPV4" => {
            let host = r.text()?;
            let allow_loopback = flag(&mut r)?;
            r.finish()?;
            put_int(
                &mut out,
                i32::from(is_allowed_lan_ipv4(host, allow_loopback)),
            );
        }
        "PARSE_MANUAL_ENDPOINT" => {
            let raw = r.text()?;
            let default_port = r.int()?;
            let allow_loopback = flag(&mut r)?;
            r.finish()?;
            match parse_manual_endpoint(raw, default_port, allow_loopback) {
                Some((host, port)) => {
                    put_int(&mut out, 1);
                    put_text(&mut out, &host);
                    put_int(&mut out, port);
                }
                None => put_int(&mut out, 0),
            }
        }
        _ => return None,
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::security;

    fn packet(action: &str) -> Vec<u8> {
        let mut out = Vec::new();
        put_text(&mut out, action);
        out
    }

    #[test]
    fn lan_ipv4_validates_rfc1918_leading_zeros_and_loopback() {
        let check = |host: &str, loopback: bool| {
            let mut req = packet("IS_LAN_IPV4");
            put_text(&mut req, host);
            put_int(&mut req, i32::from(loopback));
            let out = security::run(781, &mut req).unwrap();
            assert!(req.iter().all(|&b| b == 0));
            let mut r = Reader(&out);
            let value = r.int().unwrap();
            r.finish().unwrap();
            value == 1
        };

        for valid in [
            "10.0.0.1",
            "10.255.255.254",
            "172.16.0.1",
            "172.31.255.1",
            "192.168.1.42",
            " 192.168.0.1 ",
        ] {
            assert!(check(valid, false), "expected valid LAN IP: {valid}");
        }
        for invalid in [
            "172.15.255.255",
            "172.32.0.1",
            "192.169.1.1",
            "8.8.8.8",
            "192.168.01.1",
            "192.168.1.256",
            "192.168.1",
            "192.168.1.1.1",
            "127.0.0.1",
            "localhost",
        ] {
            assert!(!check(invalid, false), "expected rejected IP: {invalid}");
        }
        assert!(check("127.0.0.1", true));
        assert!(!check("127.0.0.2", true));
    }

    #[test]
    fn parse_manual_endpoint_checks_ports_scheme_whitespace_and_flags() {
        let parse = |raw: &str, default_port: i32, loopback: bool| {
            let mut req = packet("PARSE_MANUAL_ENDPOINT");
            put_text(&mut req, raw);
            put_int(&mut req, default_port);
            put_int(&mut req, i32::from(loopback));
            let out = security::run(781, &mut req).unwrap();
            let mut r = Reader(&out);
            let res = if r.int().unwrap() == 1 {
                Some((r.text().unwrap().to_owned(), r.int().unwrap()))
            } else {
                None
            };
            r.finish().unwrap();
            res
        };

        assert_eq!(
            parse("192.168.1.5", 45678, false),
            Some(("192.168.1.5".to_owned(), 45678))
        );
        assert_eq!(
            parse("10.0.0.2:1024", 45678, false),
            Some(("10.0.0.2".to_owned(), 1024))
        );
        assert_eq!(
            parse("172.20.1.3:65535", 45678, false),
            Some(("172.20.1.3".to_owned(), 65535))
        );
        assert_eq!(
            parse("127.0.0.1:45678", 40000, true),
            Some(("127.0.0.1".to_owned(), 45678))
        );
        for bad in [
            "",
            "http://192.168.1.5:45678",
            "192.168.1.5 :45678",
            "192.168.1.5:1023",
            "192.168.1.5:65536",
            "192.168.1.5:abc",
            "192.168.1.5:1234:5678",
            "8.8.8.8:45678",
            "127.0.0.1:45678",
        ] {
            assert_eq!(
                parse(bad, 45678, false),
                None,
                "expected rejected endpoint: {bad}"
            );
        }

        let mut bad_flag = packet("IS_LAN_IPV4");
        put_text(&mut bad_flag, "192.168.1.5");
        put_int(&mut bad_flag, 2);
        assert_eq!(security::run(781, &mut bad_flag), None);
        assert_eq!(security::run(781, &mut packet("UNKNOWN")), None);
    }
}
