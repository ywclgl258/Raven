//! DLNA control has a single request per connection. Resolve no hostnames and never
//! feed an address received in a response back into this transport.
use super::{response, Result, LINE};
use std::{
    io::{self, BufReader, Read, Write},
    net::{Ipv4Addr, SocketAddr, TcpStream},
    time::{Duration, Instant},
};

pub fn renderer(authority: &str) -> Option<SocketAddr> {
    let (host, port) = match authority.split_once(':') {
        None => (authority, 80),
        Some((host, port)) if port.bytes().all(|v| v.is_ascii_digit()) => {
            (host, port.parse().ok()?)
        }
        _ => return None,
    };
    let ip = host.parse::<Ipv4Addr>().ok()?;
    (ip.is_private() && port != 0).then(|| SocketAddr::from((ip, port)))
}

struct Guarded<F> {
    socket: TcpStream,
    deadline: Instant,
    check: F,
}

impl<F: FnMut() -> Result<()>> Read for Guarded<F> {
    fn read(&mut self, dst: &mut [u8]) -> Result<usize> {
        loop {
            (self.check)()?;
            let remaining = self
                .deadline
                .checked_duration_since(Instant::now())
                .filter(|d| !d.is_zero())
                .ok_or(io::ErrorKind::TimedOut)?;
            self.socket
                .set_read_timeout(Some(remaining.min(Duration::from_millis(250))))?;
            match self.socket.read(dst) {
                Err(err)
                    if matches!(
                        err.kind(),
                        io::ErrorKind::WouldBlock | io::ErrorKind::TimedOut
                    ) =>
                {
                    continue
                }
                result => return result,
            }
        }
    }
}

pub fn transfer(
    endpoint: SocketAddr,
    request: &[u8],
    body: &[u8],
    mut check: impl FnMut() -> Result<()>,
) -> Result<Vec<u8>> {
    check()?;
    let mut socket = TcpStream::connect_timeout(&endpoint, Duration::from_secs(5))?;
    socket.set_write_timeout(Some(Duration::from_secs(8)))?;
    check()?;
    socket.write_all(request)?;
    if !body.is_empty() {
        check()?;
        socket.write_all(body)?;
    }
    let guard = Guarded {
        socket,
        deadline: Instant::now() + Duration::from_secs(8),
        check,
    };
    response(&mut BufReader::with_capacity(LINE, guard))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::lan_http::invalid;
    use std::net::TcpListener;

    #[test]
    fn restrict_to_numeric_private_destinations() {
        for addr in ["172.16.0.2", "192.168.1.2:80", "10.0.0.1:9999"] {
            assert!(renderer(addr).is_some());
        }
        for addr in [
            "localhost",
            "127.0.0.1",
            "169.254.1.1",
            "0.0.0.0",
            "[::1]",
            "172.32.1.1",
            "10.0.0.1:0",
            "10.0.0.1:65536",
            "user@192.168.1.1",
            "10.0.0.1:80\r\n",
        ] {
            assert!(renderer(addr).is_none());
        }
    }

    #[test]
    fn real_socket_single_send_chunked_and_cancellation() {
        let server = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).unwrap();
        let addr = server.local_addr().unwrap();
        let request = b"POST / HTTP/1.1\r\nContent-Length: 3\r\n\r\n";
        let client = std::thread::spawn(move || {
            let (mut conn, _) = server.accept().unwrap();
            conn.set_read_timeout(Some(Duration::from_secs(2))).unwrap();
            let mut seen = vec![0; request.len() + 3];
            conn.read_exact(&mut seen).unwrap();
            assert_eq!(seen, [request.as_slice(), b"abc"].concat());
            conn.write_all(
                b"HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n2\r\nok\r\n0\r\n\r\n",
            )
            .unwrap();
        });
        assert!(transfer(addr, request, b"abc", || Err(invalid())).is_err());
        assert_eq!(
            &transfer(addr, request, b"abc", || Ok(())).unwrap()[4..],
            b"ok"
        );
        client.join().unwrap();
    }
}
