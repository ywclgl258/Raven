//! RVNSYNC1 discovery. A beacon advertises a candidate only, never a trusted peer.
use super::{allowed, Error, Result, MAX_PEERS};
use crate::{
    network::https::runtime, put_int, put_text, security::lan_sync::valid_device_id, wire::Reader,
};
use serde::{Deserialize, Serialize};
use socket2::{Domain, Socket, Type};
use std::{
    collections::HashMap,
    future::poll_fn,
    io,
    net::{IpAddr, Ipv4Addr, SocketAddr},
    sync::{Arc, LazyLock, Mutex},
    task::{Context, Poll},
    time::Duration,
};
use tokio::{io::ReadBuf, net::UdpSocket, time::timeout};

const PORT: u16 = 45873;
const MAX_BYTES: usize = 1024;
const MAX_TARGETS: usize = 32;
const POLL_TIME: Duration = Duration::from_millis(150);

#[derive(Serialize, Deserialize, Default, PartialEq)]
#[serde(rename_all = "UPPERCASE")]
enum Kind {
    #[default]
    Announce,
    Probe,
}

fn magic() -> String {
    "RVNSYNC1".into()
}

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct Beacon {
    #[serde(default = "magic")]
    magic: String,
    version: i32,
    #[serde(default)]
    kind: Kind,
    device_id: String,
    device_name: String,
    #[serde(default)]
    app_version: String,
    tcp_port: i32,
}

impl Beacon {
    fn decode(data: &[u8]) -> Option<Self> {
        if data.len() > MAX_BYTES || !data.trim_ascii_start().starts_with(b"{") {
            return None;
        }
        let mut b: Self = serde_json::from_slice(data).ok()?;
        if b.magic != "RVNSYNC1"
            || b.version != 2
            || !valid_device_id(&b.device_id)
            || (b.kind == Kind::Announce && !(1024..=65535).contains(&b.tcp_port))
        {
            return None;
        }
        // Android limits both labels to 32 UTF-16 units. Keep surrogate pairs intact.
        for label in [&mut b.device_name, &mut b.app_version] {
            let mut units = 0;
            *label = label
                .trim()
                .chars()
                .take_while(|c| {
                    units += c.len_utf16();
                    units <= 32
                })
                .collect();
        }
        if b.device_name.trim().is_empty() {
            b.device_name = "Raven 设备".into();
        }
        Some(b)
    }

    fn encode(&self) -> Result<Vec<u8>> {
        serde_json::to_vec(self).map_err(|_| Error::Protocol)
    }
}

struct Session {
    socket: Mutex<Option<UdpSocket>>,
    loopback: bool,
    local_id: String,
    announce: Vec<u8>,
    probe: Vec<u8>,
}

#[derive(Default)]
struct Registry {
    next: i32,
    sessions: HashMap<i32, Arc<Session>>,
}
static REGISTRY: LazyLock<Mutex<Registry>> = LazyLock::new(Mutex::default);

fn bind(loopback: bool) -> io::Result<UdpSocket> {
    let socket = Socket::new(Domain::IPV4, Type::DGRAM, None)?;
    socket.set_nonblocking(true)?;
    if loopback {
        socket.bind(&SocketAddr::from((Ipv4Addr::LOCALHOST, 0)).into())?;
    } else {
        socket.set_reuse_address(true)?;
        socket.set_broadcast(true)?;
        socket
            .bind(&SocketAddr::from((Ipv4Addr::UNSPECIFIED, PORT)).into())
            .or_else(|_| socket.bind(&SocketAddr::from((Ipv4Addr::UNSPECIFIED, 0)).into()))?;
    }
    UdpSocket::from_std(socket.into())
}

pub fn start(loopback: bool, data: &[u8]) -> Result<(i32, u16)> {
    let mut local = Beacon::decode(data).ok_or(Error::Protocol)?;
    if local.kind != Kind::Announce {
        return Err(Error::Protocol);
    }
    let announce = local.encode()?;
    local.kind = Kind::Probe;
    let probe = local.encode()?;
    let _guard = runtime().map_err(|_| Error::Transport)?.enter();
    let mut registry = REGISTRY.lock().map_err(|_| Error::Closed)?;
    if registry.sessions.len() >= MAX_PEERS {
        return Err(Error::Busy);
    }
    let id = registry.next.checked_add(1).ok_or(Error::Busy)?;
    let socket = bind(loopback)?;
    let port = socket.local_addr()?.port();
    registry.next = id;
    registry.sessions.insert(
        id,
        Arc::new(Session {
            socket: Mutex::new(Some(socket)),
            loopback,
            local_id: local.device_id,
            announce,
            probe,
        }),
    );
    Ok((id, port))
}

pub fn stop(id: i32) -> Result<()> {
    let session = REGISTRY
        .lock()
        .map_err(|_| Error::Closed)?
        .sessions
        .remove(&id)
        .ok_or(Error::Closed)?;
    session.socket.lock().map_err(|_| Error::Closed)?.take();
    Ok(())
}

impl Session {
    // Keep the descriptor locked only during a nonblocking poll. Stop can release
    // the port immediately, even when a different thread is awaiting a packet.
    async fn io<T>(
        &self,
        mut poll: impl FnMut(&UdpSocket, &mut Context<'_>) -> Poll<io::Result<T>>,
    ) -> Result<T> {
        poll_fn(|cx| {
            let socket = self.socket.lock().map_err(|_| Error::Closed)?;
            poll(socket.as_ref().ok_or(Error::Closed)?, cx).map_err(Error::from)
        })
        .await
    }

    async fn send(&self, data: &[u8], target: SocketAddr) -> Result<()> {
        self.io(|socket, cx| socket.poll_send_to(cx, data, target))
            .await?;
        Ok(())
    }

    async fn broadcast(&self, probe: bool, targets: &[Ipv4Addr]) -> Result<()> {
        if self.loopback || targets.is_empty() {
            return Err(Error::Protocol);
        }
        // One disconnected interface must not prevent the others from announcing.
        let mut sent = false;
        for packet in [probe.then_some(&self.probe), Some(&self.announce)]
            .into_iter()
            .flatten()
        {
            for &ip in targets {
                match self.send(packet, (ip, PORT).into()).await {
                    Ok(()) => sent = true,
                    Err(Error::Transport) => continue,
                    Err(e) => return Err(e),
                }
            }
        }
        sent.then_some(()).ok_or(Error::Transport)
    }

    async fn receive(&self, out: &mut Vec<u8>) -> Result<()> {
        // An extra byte prevents a valid 1024-byte prefix from hiding an oversized datagram.
        let mut data = [0; MAX_BYTES + 1];
        loop {
            let mut buf = ReadBuf::new(&mut data);
            let sender = self
                .io(|socket, cx| {
                    let packet = socket.poll_recv_from(cx, &mut buf);
                    // Winsock reports WSAEMSGSIZE instead of truncating a large datagram.
                    #[cfg(windows)]
                    if matches!(&packet, Poll::Ready(Err(e)) if e.raw_os_error() == Some(10040)) {
                        return Poll::Ready(Ok(None));
                    }
                    packet.map_ok(Some)
                })
                .await?;
            let Some(sender) = sender else { continue };
            let IpAddr::V4(ip) = sender.ip() else {
                continue;
            };
            if !allowed(ip, self.loopback) {
                continue;
            }
            let Some(beacon) = Beacon::decode(buf.filled()) else {
                continue;
            };
            if beacon.device_id == self.local_id {
                continue;
            }
            if beacon.kind == Kind::Probe {
                let target = if self.loopback {
                    sender
                } else {
                    (ip, PORT).into()
                };
                self.send(&self.announce, target).await?;
                continue;
            }
            let encoded = beacon.encode()?;
            put_text(out, &ip.to_string());
            put_int(out, encoded.len() as i32);
            out.extend(encoded);
            return Ok(());
        }
    }
}

fn valid_target(ip: Ipv4Addr) -> bool {
    ip == Ipv4Addr::BROADCAST || (ip.is_private() && ip.to_bits() & 3 == 3)
}

pub fn discover(id: i32, mode: i32, targets: &[Ipv4Addr], out: &mut Vec<u8>) -> Result<()> {
    if targets.len() > MAX_TARGETS || targets.iter().any(|ip| !valid_target(*ip)) {
        return Err(Error::Protocol);
    }
    let session = REGISTRY
        .lock()
        .map_err(|_| Error::Closed)?
        .sessions
        .get(&id)
        .cloned()
        .ok_or(Error::Closed)?;
    runtime().map_err(|_| Error::Transport)?.block_on(async {
        timeout(POLL_TIME, async {
            match mode {
                0 => session.receive(out).await,
                1 | 2 => session.broadcast(mode == 2, targets).await,
                _ => Err(Error::Protocol),
            }
        })
        .await
        .map_err(|_| Error::Timeout)?
    })
}

pub(super) fn targets(r: &mut Reader<'_>) -> Option<Vec<Ipv4Addr>> {
    let count = r.count()?;
    if count > MAX_TARGETS {
        return None;
    }
    let mut targets = Vec::with_capacity(count);
    for _ in 0..count {
        let ip = r.text()?.parse().ok()?;
        // Ignore public interfaces and non-broadcast destinations.
        if valid_target(ip) {
            targets.push(ip);
        }
    }
    Some(targets)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::lansync::run;
    use std::net::UdpSocket as Sender;

    const LOCAL: &str = r#"{"version":2,"deviceId":"dev-a","deviceName":"Tablet","tcpPort":45874}"#;
    const PEER: &str = r#"{"version":2,"deviceId":"dev-b","deviceName":" Phone ","tcpPort":1024}"#;

    #[test]
    fn beacon_validation_matches_rvnsync_v2() {
        let mut sample: serde_json::Value = serde_json::from_str(PEER).unwrap();
        for (field, value) in [
            ("version", 1.into()),
            ("magic", "other".into()),
            ("kind", "unknown".into()),
            ("deviceId", "".into()),
            ("deviceId", "peer!".into()),
            ("deviceId", "x".repeat(65).into()),
            ("tcpPort", 1023.into()),
            ("tcpPort", 65536.into()),
        ] {
            let mut bad = sample.clone();
            bad[field] = value;
            assert!(Beacon::decode(&serde_json::to_vec(&bad).unwrap()).is_none());
        }
        sample["deviceName"] = "  ".into();
        sample["appVersion"] = "🪶".repeat(18).into();
        sample["unknown"] = true.into();
        let b = Beacon::decode(&serde_json::to_vec(&sample).unwrap()).unwrap();
        assert_eq!(b.device_name, "Raven 设备");
        assert_eq!(b.app_version, "🪶".repeat(16));
        assert!(
            Beacon::decode(br#"{"deviceId":"dev-b","deviceName":"a","tcpPort":1024}"#).is_none()
        );
        assert!(Beacon::decode(&[0xff; 64]).is_none());
    }

    #[test]
    fn loopback_ignores_self_and_oversize_replies_to_probe_then_releases_port() {
        let mut request = 1i32.to_be_bytes().to_vec();
        put_text(&mut request, LOCAL);
        let opened = run(807, &request).unwrap();
        let mut r = Reader(&opened);
        assert_eq!(r.int(), Some(0));
        let id = r.int().unwrap();
        let addr = (Ipv4Addr::LOCALHOST, r.int().unwrap() as u16);
        r.finish().unwrap();

        let peer = Sender::bind((Ipv4Addr::LOCALHOST, 0)).unwrap();
        peer.set_read_timeout(Some(Duration::from_secs(1))).unwrap();
        let mut oversized = PEER.replace("dev-b", "oversized").into_bytes();
        oversized.resize(MAX_BYTES + 8, b' ');
        let probe =
            br#"{"kind":"PROBE","version":2,"deviceId":"dev-b","deviceName":"a","tcpPort":0}"#;
        for data in [LOCAL.as_bytes(), &oversized, probe, PEER.as_bytes()] {
            peer.send_to(data, addr).unwrap();
        }

        let mut poll = id.to_be_bytes().to_vec();
        put_int(&mut poll, 0);
        let result = run(808, &poll).unwrap();
        let mut r = Reader(&result);
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.text(), Some("127.0.0.1"));
        let found = Beacon::decode(r.bytes().unwrap()).unwrap();
        assert_eq!(found.device_id, "dev-b");
        assert_eq!(found.device_name, "Phone");
        r.finish().unwrap();

        let mut reply = [0; MAX_BYTES];
        let size = peer.recv(&mut reply).unwrap();
        let response = Beacon::decode(&reply[..size]).unwrap();
        assert!(response.kind == Kind::Announce);
        assert_eq!(response.device_id, "dev-a");
        assert_eq!(
            discover(id, 2, &[Ipv4Addr::BROADCAST], &mut vec![]),
            Err(Error::Protocol)
        );
        assert!(run(809, &poll).is_none());
        assert_eq!(run(809, &id.to_be_bytes()).unwrap(), [0; 4]);
        assert_eq!(
            run(808, &poll).unwrap(),
            (Error::Closed as i32).to_be_bytes()
        );
        assert!(Sender::bind(addr).is_ok());
    }
}
