//! HTTP/1.1 for the DLNA control channel only. Use a numeric RFC1918 endpoint or caller-owned
//! streams, never follow redirects, replay a POST or retain handles.
pub mod socket;
use crate::wire::Reader;
use std::io::{self, BufRead, Read};

pub const BODY: usize = 512 << 10;
pub const HEAD: usize = 64 << 10;
pub const LINE: usize = 8192;
pub type Result<T, E = io::Error> = std::result::Result<T, E>;
pub fn invalid() -> io::Error {
    io::ErrorKind::InvalidData.into()
}

pub fn head(packet: &[u8], size: Option<usize>) -> Option<Vec<u8>> {
    let mut r = Reader(packet);
    let method = r.text()?;
    let target = r.text()?;
    let host = r.text()?;
    if !matches!((method, size), ("POST", Some(_)) | ("GET", None))
        || !target.starts_with('/')
        || host.is_empty()
        || [host, target]
            .iter()
            .any(|s| s.chars().any(|c| c.is_control() || c.is_whitespace()))
    {
        return None;
    }
    let mut out = format!(
        "{method} {target} HTTP/1.1\r\nHost: {host}\r\nConnection: close\r\nUser-Agent: RavenLanCast/1.0\r\n"
    );
    let mut accept = false;
    for _ in 0..r.count()? {
        let key = r.text()?;
        let value = r.text()?;
        if value.chars().any(char::is_control) {
            return None;
        }
        match key.to_ascii_lowercase().as_str() {
            "accept" => accept = true,
            "soapaction" | "content-type" => {}
            _ => return None,
        }
        out.push_str(&format!("{key}: {value}\r\n"));
    }
    r.finish()?;
    if !accept {
        out.push_str("Accept: */*\r\n");
    }
    if let Some(size) = size {
        out.push_str(&format!("Content-Length: {size}\r\n"));
    }
    out.push_str("\r\n");
    if out.len() > HEAD {
        return None;
    }
    Some(
        out.chars()
            .map(|ch| u8::try_from(ch).unwrap_or(b'?'))
            .collect(),
    )
}

fn line(input: &mut impl BufRead, budget: &mut usize) -> Result<Vec<u8>> {
    let mut bytes = Vec::new();
    let n = input
        .take((LINE + 2) as u64)
        .read_until(b'\n', &mut bytes)?;
    *budget = budget.checked_sub(n).ok_or_else(invalid)?;
    if bytes.pop() != Some(b'\n') {
        return Err(invalid());
    }
    if bytes.last() == Some(&b'\r') {
        bytes.pop();
    }
    if bytes.len() > LINE || bytes.contains(&b'\r') {
        return Err(invalid());
    }
    Ok(bytes)
}

fn append_exact(input: &mut impl Read, out: &mut Vec<u8>, size: usize) -> Result<()> {
    let start = out.len();
    if size > BODY + 4 - start {
        return Err(invalid());
    }
    out.resize(start + size, 0);
    input.read_exact(&mut out[start..])
}

pub fn response(input: &mut impl BufRead) -> Result<Vec<u8>> {
    let mut budget = HEAD;
    let status = line(input, &mut budget)?;
    let status = std::str::from_utf8(&status).map_err(|_| invalid())?;
    let mut parts = status.split_ascii_whitespace();
    if !matches!(parts.next(), Some("HTTP/1.0" | "HTTP/1.1")) {
        return Err(invalid());
    }
    let code = parts
        .next()
        .ok_or_else(invalid)?
        .parse::<i32>()
        .map_err(|_| invalid())?;
    if !(100..=599).contains(&code) {
        return Err(invalid());
    }
    let mut length = None;
    let mut chunked = false;
    loop {
        let header = line(input, &mut budget)?;
        if header.is_empty() {
            break;
        }
        let Some(colon) = header.iter().position(|&v| v == b':') else {
            continue;
        };
        let key = &header[..colon];
        let value = header[colon + 1..].trim_ascii();
        if key.eq_ignore_ascii_case(b"content-length") {
            let n = std::str::from_utf8(value)
                .map_err(|_| invalid())?
                .parse::<usize>()
                .map_err(|_| invalid())?;
            if length.is_some_and(|old| old != n) {
                return Err(invalid());
            }
            length = Some(n);
        }
        if key.eq_ignore_ascii_case(b"transfer-encoding") {
            if !value.eq_ignore_ascii_case(b"chunked") {
                return Err(invalid());
            }
            chunked = true;
        }
    }
    let mut out = code.to_be_bytes().to_vec();
    if (300..400).contains(&code) || code == 204 {
        return Ok(out);
    }
    if chunked {
        if length.is_some() {
            return Err(invalid());
        }
        // Bound framing overhead independently of the XML body and trailer budget.
        let mut framing = BODY * 6 + HEAD;
        loop {
            let row = line(input, &mut framing)?;
            let token = row
                .split(|&x| x == b';')
                .next()
                .ok_or_else(invalid)?
                .trim_ascii();
            if !token.iter().all(u8::is_ascii_hexdigit) {
                return Err(invalid());
            }
            let n = usize::from_str_radix(std::str::from_utf8(token).map_err(|_| invalid())?, 16)
                .map_err(|_| invalid())?;
            if n == 0 {
                while !line(input, &mut budget)?.is_empty() {}
                break;
            }
            append_exact(input, &mut out, n)?;
            if !line(input, &mut framing)?.is_empty() {
                return Err(invalid());
            }
        }
    } else if let Some(n) = length {
        append_exact(input, &mut out, n)?;
    } else {
        input.take((BODY + 1) as u64).read_to_end(&mut out)?;
        if out.len() > BODY + 4 {
            return Err(invalid());
        }
    }
    Ok(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn accepts_bounded_bodies_and_rejects_ambiguous_or_truncated_responses() {
        for data in [
            "Content-Length: 3\r\n\r\nabc",
            "Transfer-Encoding: chunked\r\n\r\n3;key=1\r\nabc\r\n0\r\nTag: a\r\n\r\n",
            "Connection: close\r\n\r\nabc",
        ] {
            let raw = format!("HTTP/1.1 200 OK\r\n{data}");
            assert_eq!(&response(&mut raw.as_bytes()).unwrap()[4..], b"abc");
        }
        for data in [
            "Content-Length: 9\r\n\r\nabc",
            "Content-Length: 999999\r\n\r\n",
            "Transfer-Encoding: chunked\r\nContent-Length: 0\r\n\r\n0\r\n\r\n",
            "Transfer-Encoding: chunked\r\n\r\nFFFFFFFFFFFFFFFF\r\n",
        ] {
            let raw = format!("HTTP/1.1 200 OK\r\n{data}");
            assert!(response(&mut raw.as_bytes()).is_err());
        }
    }
}
