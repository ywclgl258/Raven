//! DLNA control has a single request per connection. Resolve no hostnames and never
//! feed an address received in a response back into this transport.
use super::{head, invalid, response, Reader, Result, BODY, HEAD, LINE};
use jni::{
    objects::{JByteArray, JClass, JObject},
    sys::jbyteArray,
    JNIEnv,
};
use std::{
    io::{self, BufReader, Read, Write},
    net::{Ipv4Addr, SocketAddr, TcpStream},
    panic::{catch_unwind, AssertUnwindSafe},
    ptr::null_mut,
    time::{Duration, Instant},
};

fn renderer(authority: &str) -> Option<SocketAddr> {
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

fn transfer(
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

fn read_bytes(env: &mut JNIEnv<'_>, bytes: &JByteArray<'_>, max: usize) -> Option<Vec<u8>> {
    if bytes.is_null() {
        return None;
    }
    let size = env.get_array_length(bytes).ok()? as usize;
    if env.exception_check().ok()? || size > max {
        return None;
    }
    let mut out = vec![0u8; size];
    if size > 0 {
        env.get_byte_array_region(bytes, 0, bytemuck::cast_slice_mut(&mut out))
            .ok()?;
    }
    (!env.exception_check().ok()?).then_some(out)
}

#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_media_cast_NativeLanHttp_requestV1(
    mut env: JNIEnv,
    _: JClass,
    packet: JByteArray,
    body: JByteArray,
    guard: JObject,
) -> jbyteArray {
    let result = catch_unwind(AssertUnwindSafe(|| {
        if guard.is_null() {
            return None;
        }
        let bytes = read_bytes(&mut env, &packet, HEAD)?;
        let mut reader = Reader(&bytes);
        reader.text()?;
        reader.text()?;
        let endpoint = renderer(reader.text()?)?;
        let payload = if body.is_null() {
            None
        } else {
            Some(read_bytes(&mut env, &body, BODY)?)
        };
        let header = head(&bytes, payload.as_ref().map(Vec::len))?;
        let reply = transfer(
            endpoint,
            &header,
            payload.as_deref().unwrap_or_default(),
            || {
                env.call_method(&guard, "run", "()V", &[])
                    .map_err(|_| invalid())?;
                Ok(())
            },
        );
        if env.exception_check().ok()? {
            return None;
        }
        let data = match reply {
            Ok(data) => data,
            Err(e)
                if matches!(
                    e.kind(),
                    io::ErrorKind::TimedOut | io::ErrorKind::WouldBlock
                ) =>
            {
                let _ = env.throw_new("java/net/SocketTimeoutException", "LAN control timeout");
                return None;
            }
            Err(_) => return None,
        };
        let out = env.byte_array_from_slice(&data).ok()?;
        (!env.exception_check().ok()?).then(|| out.into_raw())
    }))
    .ok()
    .flatten();
    #[cfg(feature = "device-metrics")]
    crate::device_metrics::record(804, result.is_some());
    if let Some(out) = result {
        return out;
    }
    if matches!(env.exception_check(), Ok(false)) {
        let _ = env.throw_new("java/io/IOException", "LAN HTTP transport failed");
    }
    null_mut()
}

#[cfg(test)]
mod tests {
    use super::*;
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
