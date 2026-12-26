//! Bounded LAN transport for RVNL v2. The host must complete PAKE or trusted
//! authentication before enabling snapshot and media frames.
mod bridge;
mod snapshot;
use snapshot::{receive_snapshot, send_snapshot};
pub mod discovery;
pub mod pairing;
pub mod protocol;
pub mod transfer;
use crate::network::https::runtime;
pub use bridge::run;
use std::{
    collections::HashMap,
    future::{poll_fn, Future},
    io,
    net::{Ipv4Addr, Shutdown},
    pin::pin,
    sync::{
        atomic::{AtomicU32, Ordering},
        Arc, LazyLock, Mutex,
    },
    task::Poll,
    time::{Duration, Instant},
};
use tokio::{
    io::{AsyncReadExt, AsyncWriteExt},
    net::{TcpListener, TcpStream},
    sync::watch,
    time::timeout,
};

const MAX_PEERS: usize = 8;
const MAX_HANDSHAKE: usize = 16 << 10;
const MAX_FRAME: usize = 17 << 20;
const MAX_TIMEOUT: u32 = 300_000;

#[derive(Debug, PartialEq, Eq, Clone, Copy)]
#[repr(i32)]
pub enum Error {
    Closed = 1,
    Timeout = 2,
    Protocol = 3,
    Oversize = 4,
    Busy = 5,
    Transport = 6,
    Auth = 7,
    Validation = 8,
    Checksum = 9,
    Interrupted = 10,
}
type Result<T> = std::result::Result<T, Error>;
impl From<io::Error> for Error {
    fn from(_: io::Error) -> Self {
        Self::Transport
    }
}

struct Listener {
    socket: Mutex<Option<TcpListener>>,
    cancelled: watch::Sender<Option<Error>>,
    loopback: bool,
    capacity: usize,
    handshake_ms: u32,
}

struct Peer {
    parent: i32,
    reader: tokio::sync::Mutex<tokio::net::tcp::OwnedReadHalf>,
    writer: tokio::sync::Mutex<tokio::net::tcp::OwnedWriteHalf>,
    shutdown: std::net::TcpStream,
    cancelled: watch::Sender<Option<Error>>,
    deadline: Instant,
    authenticated_ms: AtomicU32,
    protocol: Mutex<protocol::State>,
}

impl Peer {
    fn close(&self, reason: Error) {
        self.cancelled.send_replace(Some(reason));
        let _ = self.shutdown.shutdown(Shutdown::Both);
    }

    fn budget(&self) -> Result<(Duration, usize)> {
        let ms = self.authenticated_ms.load(Ordering::Acquire);
        if ms != 0 {
            return Ok((Duration::from_millis(ms.into()), MAX_FRAME));
        }
        let time = self
            .deadline
            .checked_duration_since(Instant::now())
            .ok_or(Error::Timeout)?;
        Ok((time, MAX_HANDSHAKE))
    }
}

#[derive(Default)]
struct Hub {
    next: i32,
    listeners: HashMap<i32, Arc<Listener>>,
    peers: HashMap<i32, Arc<Peer>>,
}
static HUB: LazyLock<Mutex<Hub>> = LazyLock::new(Mutex::default);
fn hub() -> std::sync::MutexGuard<'static, Hub> {
    HUB.lock().unwrap_or_else(|e| e.into_inner())
}

impl Hub {
    fn id(&mut self) -> Result<i32> {
        self.next = self.next.checked_add(1).ok_or(Error::Busy)?;
        Ok(self.next)
    }
}

fn wait<T>(future: impl Future<Output = io::Result<T>>, duration: Duration) -> Result<T> {
    runtime().map_err(|_| Error::Transport)?.block_on(async {
        timeout(duration, future)
            .await
            .map_err(|_| Error::Timeout)?
            .map_err(Error::from)
    })
}

// On Windows, shutting down a cloned socket can notify the remote end without
// waking the local readiness waiter. Remember cancellation even if it precedes
// the first poll, and drop the pending I/O future as soon as the handle closes.
fn wait_io<T>(
    cancelled: &watch::Sender<Option<Error>>,
    future: impl Future<Output = io::Result<T>>,
    duration: Duration,
) -> Result<T> {
    let mut receiver = cancelled.subscribe();
    let mut closed = pin!(receiver.wait_for(Option::is_some));
    let mut io = pin!(future);
    wait(
        poll_fn(|cx| match closed.as_mut().poll(cx) {
            Poll::Ready(reason) => {
                let error = reason.ok().and_then(|r| *r).unwrap_or(Error::Closed);
                Poll::Ready(Ok(Err(error)))
            }
            Poll::Pending => io.as_mut().poll(cx).map(|r| r.map(Ok)),
        }),
        duration,
    )?
}

pub fn start(port: u16, loopback: bool, capacity: usize, handshake_ms: u32) -> Result<(i32, u16)> {
    if (port != 0 && port < 1024)
        || !(1..=MAX_PEERS).contains(&capacity)
        || !(1..=12000).contains(&handshake_ms)
    {
        return Err(Error::Protocol);
    }
    let addr = if loopback {
        Ipv4Addr::LOCALHOST
    } else {
        Ipv4Addr::UNSPECIFIED
    };
    let socket = wait(TcpListener::bind((addr, port)), Duration::from_secs(2))?;
    let bound = socket.local_addr()?.port();
    let mut state = hub();
    if state.listeners.len() >= MAX_PEERS {
        return Err(Error::Busy);
    }
    let id = state.id()?;
    state.listeners.insert(
        id,
        Arc::new(Listener {
            socket: Mutex::new(Some(socket)),
            cancelled: watch::Sender::new(None),
            loopback,
            capacity,
            handshake_ms,
        }),
    );
    Ok((id, bound))
}

fn allowed(addr: Ipv4Addr, loopback: bool) -> bool {
    if loopback {
        addr == Ipv4Addr::LOCALHOST
    } else {
        addr.is_private()
    }
}

fn register(stream: TcpStream, parent: i32, capacity: usize, handshake_ms: u32) -> Result<i32> {
    stream.set_nodelay(true)?;
    let shutdown = stream.into_std()?;
    let rt = runtime().map_err(|_| Error::Transport)?;
    let _guard = rt.enter();
    let (reader, writer) = TcpStream::from_std(shutdown.try_clone()?)?.into_split();
    let mut state = hub();
    if parent != 0 && !state.listeners.contains_key(&parent) {
        return Err(Error::Closed);
    }
    if state.peers.values().filter(|p| p.parent == parent).count() >= capacity {
        return Err(Error::Busy);
    }
    let id = state.id()?;
    let lifetime = Duration::from_millis(handshake_ms.into());
    state.peers.insert(
        id,
        Arc::new(Peer {
            parent,
            reader: tokio::sync::Mutex::new(reader),
            writer: tokio::sync::Mutex::new(writer),
            shutdown,
            cancelled: watch::Sender::new(None),
            deadline: Instant::now() + lifetime,
            authenticated_ms: AtomicU32::new(0),
            protocol: Mutex::new(protocol::State::Fresh),
        }),
    );
    rt.spawn(async move {
        tokio::time::sleep(lifetime).await;
        let mut state = hub();
        if state
            .peers
            .get(&id)
            .is_some_and(|p| p.authenticated_ms.load(Ordering::Acquire) == 0)
        {
            if let Some(peer) = state.peers.remove(&id) {
                peer.close(Error::Timeout);
            }
        }
    });
    Ok(id)
}

pub fn connect(addr: Ipv4Addr, port: u16, loopback: bool) -> Result<i32> {
    if !allowed(addr, loopback) || port < 1024 {
        return Err(Error::Protocol);
    }
    let stream = wait(TcpStream::connect((addr, port)), Duration::from_secs(6))?;
    register(stream, 0, MAX_PEERS, 12000)
}

pub fn poll_event(id: i32) -> Result<(i32, Ipv4Addr)> {
    let listener = hub().listeners.get(&id).cloned().ok_or(Error::Closed)?;
    let (stream, addr) = wait_io(
        &listener.cancelled,
        poll_fn(|cx| {
            let guard = listener
                .socket
                .lock()
                .map_err(|_| io::ErrorKind::NotConnected)?;
            guard
                .as_ref()
                .ok_or(io::ErrorKind::NotConnected)?
                .poll_accept(cx)
        }),
        Duration::from_millis(150),
    )?;
    let std::net::IpAddr::V4(ip) = addr.ip() else {
        return Err(Error::Protocol);
    };
    if !allowed(ip, listener.loopback) {
        return Err(Error::Protocol);
    }
    Ok((
        register(stream, id, listener.capacity, listener.handshake_ms)?,
        ip,
    ))
}

pub fn stop(id: i32) -> Result<()> {
    let listener = {
        let mut state = hub();
        if let Some(peer) = state.peers.remove(&id) {
            peer.close(Error::Closed);
            return Ok(());
        }
        let listener = state.listeners.remove(&id).ok_or(Error::Closed)?;
        state.peers.retain(|_, peer| {
            if peer.parent != id {
                return true;
            }
            peer.close(Error::Closed);
            false
        });
        listener
    };
    listener.cancelled.send_replace(Some(Error::Closed));
    listener.socket.lock().map_err(|_| Error::Closed)?.take();
    Ok(())
}

fn require_authenticated(id: i32) -> Result<()> {
    let state = hub();
    let peer = state.peers.get(&id).ok_or(Error::Closed)?;
    if peer.authenticated_ms.load(Ordering::Acquire) == 0 {
        return Err(Error::Auth);
    }
    Ok(())
}

pub fn authenticated(id: i32, timeout_ms: u32) -> Result<()> {
    if !(1..=MAX_TIMEOUT).contains(&timeout_ms) {
        return Err(Error::Protocol);
    }
    let state = hub();
    let peer = state.peers.get(&id).ok_or(Error::Closed)?;
    if Instant::now() >= peer.deadline {
        return Err(Error::Timeout);
    }
    peer.protocol
        .lock()
        .map_err(|_| Error::Closed)?
        .activate()?;
    peer.authenticated_ms
        .compare_exchange(0, timeout_ms, Ordering::AcqRel, Ordering::Acquire)
        .map_err(|_| Error::Protocol)?;
    Ok(())
}

pub fn send(id: i32, kind: u8, payload: &[u8]) -> Result<()> {
    let peer = hub().peers.get(&id).cloned().ok_or(Error::Closed)?;
    let (budget, max) = peer.budget()?;
    if payload.len() > max {
        return Err(Error::Oversize);
    }
    peer.protocol.lock().map_err(|_| Error::Closed)?.frame(
        peer.parent == 0,
        true,
        kind,
        payload,
    )?;
    let mut header = *b"RVNL\x02\x00\x00\x00\x00\x00";
    header[5] = kind;
    header[6..].copy_from_slice(&(payload.len() as u32).to_be_bytes());
    let result = wait_io(
        &peer.cancelled,
        async {
            let mut io = peer.writer.lock().await;
            io.write_all(&header).await?;
            io.write_all(payload).await
        },
        budget,
    );
    if result.is_err() {
        let _ = stop(id);
    }
    result
}

pub fn receive(id: i32, limit: usize) -> Result<(u8, Vec<u8>)> {
    let peer = hub().peers.get(&id).cloned().ok_or(Error::Closed)?;
    let (budget, max) = peer.budget()?;
    let result = wait_io(
        &peer.cancelled,
        async {
            let mut io = peer.reader.lock().await;
            let mut header = [0; 10];
            io.read_exact(&mut header).await?;
            if &header[..5] != b"RVNL\x02" {
                return Ok(Err(Error::Protocol));
            }
            let len = u32::from_be_bytes(header[6..].try_into().unwrap()) as usize;
            if len > limit.min(max) {
                return Ok(Err(Error::Oversize));
            }
            let mut payload = vec![0; len];
            io.read_exact(&mut payload).await?;
            let result = peer
                .protocol
                .lock()
                .map_err(|_| Error::Closed)
                .and_then(|mut state| state.frame(peer.parent == 0, false, header[5], &payload));
            Ok(result.map(|()| (header[5], payload)))
        },
        budget,
    )
    .and_then(|r| r);
    if result.is_err() {
        let _ = stop(id);
    }
    result
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn stopping_listener_cancels_pending_local_read_without_remote_close() {
        let (listener, port) = start(0, true, 1, 12000).unwrap();
        let client = connect(Ipv4Addr::LOCALHOST, port, true).unwrap();
        let (server, _) = poll_event(listener).unwrap();
        let peer = hub().peers[&server].clone();
        let (tx, rx) = std::sync::mpsc::channel();
        let pending = std::thread::spawn(move || tx.send(receive(server, MAX_HANDSHAKE)).unwrap());
        let deadline = Instant::now() + Duration::from_secs(2);
        while peer.reader.try_lock().is_ok() {
            assert!(Instant::now() < deadline, "local read never started");
            std::thread::yield_now();
        }
        drop(peer);
        stop(listener).unwrap();
        let result = rx.recv_timeout(Duration::from_secs(2));
        stop(client).unwrap();
        pending.join().unwrap();
        assert!(
            matches!(result, Ok(Err(Error::Transport | Error::Closed))),
            "{result:?}"
        );
        let (rebound, _) = start(port, true, 1, 12000).unwrap();
        stop(rebound).unwrap();
    }

    #[test]
    fn bounded_loopback_roundtrip_and_early_size_check() {
        let (server, port) = start(0, true, 1, 12000).unwrap();
        let a = connect(Ipv4Addr::LOCALHOST, port, true).unwrap();
        let (b, _) = poll_event(server).unwrap();
        let extra = connect(Ipv4Addr::LOCALHOST, port, true).unwrap();
        assert_eq!(poll_event(server), Err(Error::Busy));
        stop(extra).unwrap();
        let data = vec![11; 1024 * 1024];
        assert_eq!(send(a, 5, &data), Err(Error::Oversize));
        send(a, 1, b"hello").unwrap();
        assert_eq!(receive(b, 32).unwrap(), (1, b"hello".to_vec()));
        authenticated(a, 25000).unwrap();
        authenticated(b, 25000).unwrap();
        let task = std::thread::spawn(move || send(b, 5, &data));
        assert_eq!(receive(a, 1 << 20).unwrap().1, vec![11; 1 << 20]);
        task.join().unwrap().unwrap();
        send(a, 3, b"1234").unwrap();
        assert_eq!(receive(b, 3), Err(Error::Oversize));
        stop(a).unwrap();
        stop(server).unwrap();
        assert_eq!(poll_event(server), Err(Error::Closed));
        assert_eq!(
            connect(Ipv4Addr::LOCALHOST, port, false),
            Err(Error::Protocol)
        );
    }
}
