//! One listener per cast. Only the selected renderer may fetch opaque routes.
//! The platform opens site-aware sources. Unread V2 chunks stay entirely in Rust.
mod source;

use super::{
    cast_protocol::{extension_for, mime_for},
    range::{self, Range},
};
use crate::{network::https::runtime, put_text, wire::Reader};
use ring::rand::{SecureRandom, SystemRandom};
use std::{
    collections::HashMap,
    io,
    net::Ipv4Addr,
    path::PathBuf,
    sync::{
        atomic::{AtomicI64, Ordering},
        mpsc, Arc, LazyLock, Mutex,
    },
    time::Duration,
};
use tokio::{
    io::{AsyncReadExt, AsyncSeekExt, AsyncWriteExt},
    net::{TcpListener, TcpStream},
    task::{JoinHandle, JoinSet},
    time::timeout,
};

const MAX_CLIENTS: usize = 8;
const MAX_HEADER: usize = 16 * 1024;
const HLS: &str = "application/vnd.apple.mpegurl";
const OCTET: &str = "application/octet-stream";

static SESSIONS: LazyLock<Mutex<HashMap<i64, Session>>> = LazyLock::new(Default::default);
static NEXT: AtomicI64 = AtomicI64::new(1);

#[derive(Clone, Eq, Hash, PartialEq)]
struct Resource {
    uri: String,
    manifest: bool,
}
impl Resource {
    fn extension(&self) -> Option<String> {
        if self.manifest {
            Some("m3u8".into())
        } else {
            extension_for(&self.uri)
        }
    }
}

#[derive(Default)]
struct Children {
    paths: HashMap<Resource, String>,
    routes: HashMap<String, Resource>,
    bytes: usize,
}

struct Relay {
    renderer: Ipv4Addr,
    base: String,
    root: Resource,
    path: String,
    mime: String,
    file: Option<PathBuf>,
    requests: mpsc::SyncSender<Vec<u8>>,
    children: Mutex<Children>,
}

struct Session {
    listener: JoinHandle<()>,
    clients: Arc<Mutex<JoinSet<()>>>,
    queue: Arc<Mutex<mpsc::Receiver<Vec<u8>>>>,
}

fn mime(value: &str) -> Option<&str> {
    let value = value.split(';').next()?.trim();
    let (a, b) = value.split_once('/')?;
    let valid = |s: &str| {
        !s.is_empty()
            && s.bytes()
                .all(|b| b.is_ascii_alphanumeric() || b"!#$&^_.+-".contains(&b))
    };
    (value.len() <= 128 && valid(a) && valid(b) && value != OCTET).then_some(value)
}

fn start(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let bind = r.text()?.parse::<Ipv4Addr>().ok()?;
    let renderer = r.text()?.parse::<Ipv4Addr>().ok()?;
    // Loopback fixtures cannot expose a listener to a LAN renderer, or vice versa.
    if !(bind.is_private() && renderer.is_private() || bind.is_loopback() && renderer.is_loopback())
    {
        return None;
    }
    let uri = r.text()?;
    let file = match r.text()? {
        "" => None,
        raw => {
            let path = PathBuf::from(raw);
            if !path.is_absolute() || !path.is_file() {
                return None;
            }
            Some(path)
        }
    };
    let hint = r.text()?;
    let manifest = super::flag(&mut r)?;
    r.finish()?;
    if uri.is_empty() || uri.len() > 16384 || manifest && file.is_some() {
        return None;
    }
    let root = Resource {
        uri: uri.into(),
        manifest,
    };
    let ext = root.extension().unwrap_or_else(|| "mp4".into());
    let path = format!("media.{ext}");
    let mime = if manifest {
        HLS
    } else {
        mime(hint).unwrap_or_else(|| mime_for(Some(&ext)))
    };
    let mut token = [0u8; 16];
    SystemRandom::new().fill(&mut token).ok()?;
    let secret: String = token.iter().map(|x| format!("{x:02x}")).collect();
    let runtime = runtime().ok()?;
    let mut sessions = SESSIONS.lock().ok()?;
    if sessions.len() >= 8 {
        return None;
    }
    let socket = runtime.block_on(TcpListener::bind((bind, 0))).ok()?;
    let base = format!("http://{}/stream/{secret}", socket.local_addr().ok()?);
    let id = NEXT.fetch_add(1, Ordering::Relaxed);
    let mut result = id.to_be_bytes().to_vec();
    put_text(&mut result, &format!("{base}/{path}"));
    put_text(&mut result, mime);
    let (requests, queue) = mpsc::sync_channel(MAX_CLIENTS);
    let relay = Arc::new(Relay {
        renderer,
        base,
        root,
        path,
        mime: mime.into(),
        file,
        requests,
        children: Mutex::default(),
    });
    let clients = Arc::new(Mutex::new(JoinSet::new()));
    let active = clients.clone();
    let listener = runtime.spawn(async move {
        while let Ok((mut client, peer)) = socket.accept().await {
            let mut active = active.lock().unwrap_or_else(|e| e.into_inner());
            while active.try_join_next().is_some() {}
            if active.len() >= MAX_CLIENTS {
                continue;
            }
            let relay = relay.clone();
            active.spawn(async move {
                // A disconnected renderer cancels only its own request.
                if peer.ip() != relay.renderer {
                    // Consume only the bounded request head before closing. Otherwise
                    // an unread request can reset TCP and discard the denial on Windows.
                    let _ = timeout(Duration::from_millis(250), read_head(&mut client)).await;
                    let _ = error(&mut client, "403 Forbidden", -1).await;
                    return;
                }
                let _ = relay.serve(&mut client).await;
            });
        }
    });
    sessions.insert(
        id,
        Session {
            listener,
            clients,
            queue: Arc::new(Mutex::new(queue)),
        },
    );
    Some(result)
}

fn close(id: i64) -> Option<()> {
    let Some(session) = SESSIONS.lock().ok()?.remove(&id) else {
        return Some(());
    };
    session.listener.abort();
    let runtime = runtime().ok()?;
    let _ = runtime.block_on(session.listener);
    let mut clients = std::mem::take(&mut *session.clients.lock().ok()?);
    runtime.block_on(clients.shutdown());
    Some(())
}

pub(super) fn run(kind: i32, mut r: Reader<'_>) -> Option<Vec<u8>> {
    match kind {
        820 => start(r),
        821 => {
            let id = r.long()?;
            r.finish()?;
            close(id)?;
            Some(1i32.to_be_bytes().to_vec())
        }
        822 => {
            let id = r.long()?;
            r.finish()?;
            let queue = SESSIONS.lock().ok()?.get(&id)?.queue.clone();
            let result = queue.lock().ok()?.recv_timeout(Duration::from_secs(1));
            Some(result.unwrap_or_else(|_| 0i64.to_be_bytes().to_vec()))
        }
        823..=824 => source::supply(kind, r),
        _ => None,
    }
}

async fn read_head(stream: &mut TcpStream) -> Option<String> {
    let mut data = vec![0; MAX_HEADER];
    let mut size = 0;
    while size < MAX_HEADER {
        let n = stream.read(&mut data[size..]).await.ok()?;
        if n == 0 {
            return None;
        }
        let from = size.saturating_sub(3);
        size += n;
        if data[from..size].windows(4).any(|x| x == b"\r\n\r\n")
            || data[from..size].windows(2).any(|x| x == b"\n\n")
        {
            data.truncate(size);
            return String::from_utf8(data).ok();
        }
    }
    None
}

async fn send(client: &mut TcpStream, bytes: &[u8]) -> io::Result<()> {
    timeout(Duration::from_secs(30), client.write_all(bytes)).await?
}

async fn headers(
    client: &mut TcpStream,
    status: &str,
    size: i64,
    content: Option<&str>,
    extra: &str,
) -> io::Result<()> {
    let mut raw = format!("HTTP/1.1 {status}\r\nConnection: close\r\nCache-Control: no-store\r\n");
    if size >= 0 {
        raw.push_str(&format!("Content-Length: {size}\r\n"))
    }
    if let Some(mime) = content {
        let op = if mime == HLS {
            "00"
        } else {
            raw.push_str("Accept-Ranges: bytes\r\n");
            "01"
        };
        raw.push_str(&format!("Content-Type: {mime}\r\ntransferMode.dlna.org: Streaming\r\ncontentFeatures.dlna.org: DLNA.ORG_OP={op};DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000\r\n"));
    }
    raw.push_str(extra);
    raw.push_str("\r\n");
    send(client, raw.as_bytes()).await
}

async fn error(client: &mut TcpStream, status: &str, total: i64) -> io::Result<()> {
    let extra = if total >= 0 {
        format!("Content-Range: bytes */{total}\r\n")
    } else {
        String::new()
    };
    headers(client, status, 0, None, &extra).await
}

async fn media_head(
    client: &mut TcpStream,
    start: Option<i64>,
    length: i64,
    total: i64,
    mime: &str,
) -> io::Result<()> {
    if let Some(first) = start {
        let last = first
            .checked_add(length - 1)
            .ok_or(io::ErrorKind::InvalidData)?;
        let size = if total < 0 {
            "*".to_owned()
        } else {
            total.to_string()
        };
        headers(
            client,
            "206 Partial Content",
            length,
            Some(mime),
            &format!("Content-Range: bytes {first}-{last}/{size}\r\n"),
        )
        .await
    } else {
        headers(client, "200 OK", length, Some(mime), "").await
    }
}

impl Relay {
    fn route(&self, target: &str) -> Result<Resource, &'static str> {
        let forbidden = "403 Forbidden";
        let (token, path) = target
            .strip_prefix("/stream/")
            .and_then(|v| v.split_once('/'))
            .ok_or(forbidden)?;
        let expected = self.base.rsplit('/').next().ok_or(forbidden)?;
        #[allow(deprecated)]
        ring::constant_time::verify_slices_are_equal(token.as_bytes(), expected.as_bytes())
            .map_err(|_| forbidden)?;
        if path == self.path {
            return Ok(self.root.clone());
        }
        self.children
            .lock()
            .ok()
            .and_then(|c| c.routes.get(path).cloned())
            .ok_or("404 Not Found")
    }

    async fn serve(&self, client: &mut TcpStream) -> io::Result<()> {
        let Ok(Some(raw)) = timeout(Duration::from_secs(5), read_head(client)).await else {
            return Ok(());
        };
        let mut lines = raw.lines();
        let mut parts = lines.next().unwrap_or_default().split(' ');
        let (Some(method), Some(target), Some("HTTP/1.0" | "HTTP/1.1"), None) =
            (parts.next(), parts.next(), parts.next(), parts.next())
        else {
            return error(client, "400 Bad Request", -1).await;
        };
        let resource = match self.route(target) {
            Ok(v) => v,
            Err(status) => return error(client, status, -1).await,
        };
        if !matches!(method, "GET" | "HEAD") {
            return headers(
                client,
                "405 Method Not Allowed",
                0,
                None,
                "Allow: GET, HEAD\r\n",
            )
            .await;
        }
        let mut ranges = lines.take_while(|l| !l.is_empty()).filter_map(|line| {
            let (key, value) = line.split_once(':')?;
            key.eq_ignore_ascii_case("range").then(|| value.trim())
        });
        let mut range = ranges.next().unwrap_or_default();
        if resource.manifest || ranges.next().is_some() {
            range = ""
        }
        if let Some(path) = &self.file {
            return self.serve_file(client, path, range, method == "HEAD").await;
        }
        self.serve_source(client, resource, range, method == "HEAD")
            .await
    }

    async fn serve_file(
        &self,
        client: &mut TcpStream,
        path: &PathBuf,
        header: &str,
        head: bool,
    ) -> io::Result<()> {
        let Ok(mut file) = tokio::fs::File::open(path).await else {
            return error(client, "502 Bad Gateway", -1).await;
        };
        let meta = file.metadata().await?;
        if !meta.is_file() {
            return error(client, "502 Bad Gateway", -1).await;
        }
        let total = i64::try_from(meta.len()).map_err(|_| io::ErrorKind::InvalidData)?;
        let (start, length) = match range::parse(header, total).unwrap_or(Range::Full) {
            Range::Partial(first, Some(last)) => (Some(first), last - first + 1),
            Range::Unsatisfiable => return error(client, "416 Range Not Satisfiable", total).await,
            _ => (None, total),
        };
        if let Some(pos) = start {
            file.seek(io::SeekFrom::Start(pos as u64)).await?;
        }
        media_head(client, start, length, total, &self.mime).await?;
        if head {
            return Ok(());
        }
        let mut buf = vec![0; 64 * 1024];
        let mut remaining = length;
        while remaining > 0 {
            let size = remaining.min(buf.len() as i64) as usize;
            let n = file.read(&mut buf[..size]).await?;
            if n == 0 {
                break;
            }
            send(client, &buf[..n]).await?;
            remaining -= n as i64;
        }
        Ok(())
    }
}
