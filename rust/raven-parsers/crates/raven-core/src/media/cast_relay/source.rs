use super::*;
use crate::network::https::{next_event, Event};
use reqwest::Url;
use tokio::sync::mpsc::{self as channel, Receiver, Sender};

const MAX_PLAYLIST: usize = 4 << 20;
const SOURCE_TIMEOUT: Duration = Duration::from_secs(45);

// A request has exactly one platform opener and a bounded, backpressured body.
// Dropping the receiver unblocks a platform drain even during session teardown.
static ACTIVE: LazyLock<Mutex<HashMap<i64, Sender<Part>>>> = LazyLock::new(Default::default);

#[derive(Default)]
struct Head {
    total: i64,
    length: i64,
    content: String,
    resolved: String,
}
enum Part {
    Opened(Head),
    Chunk(Vec<u8>),
    End,
    Failed,
    Unsatisfiable(i64),
}
struct Body {
    id: i64,
    rx: Receiver<Part>,
    head: Head,
    ended: bool,
}
impl Drop for Body {
    fn drop(&mut self) {
        ACTIVE
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .remove(&self.id);
    }
}

impl Body {
    async fn next(&mut self) -> Option<Part> {
        timeout(SOURCE_TIMEOUT, self.rx.recv()).await.ok()?
    }
    async fn chunk(&mut self) -> io::Result<Option<Vec<u8>>> {
        if self.ended {
            return Ok(None);
        }
        match self.next().await {
            Some(Part::Chunk(bytes)) => Ok(Some(bytes)),
            Some(Part::End) => {
                self.ended = true;
                Ok(None)
            }
            _ => Err(io::ErrorKind::UnexpectedEof.into()),
        }
    }
}

pub(super) fn supply(kind: i32, mut r: Reader<'_>) -> Option<Vec<u8>> {
    let id = r.long()?;
    let Some(sender) = ACTIVE.lock().ok()?.get(&id).cloned() else {
        return Some(0i32.to_be_bytes().to_vec());
    };
    let part = if kind == 824 {
        let handle = u64::try_from(r.long()?).ok()?;
        r.finish()?;
        loop {
            if sender.is_closed() {
                return Some(0i32.to_be_bytes().to_vec());
            }
            match next_event(handle, 150) {
                Some(Event::Chunk(chunk)) => {
                    if sender.blocking_send(Part::Chunk(chunk)).is_err() {
                        return Some(0i32.to_be_bytes().to_vec());
                    }
                }
                Some(Event::Pending) => continue,
                Some(Event::Done) => break Part::End,
                _ => break Part::Failed,
            }
        }
    } else {
        let part = match r.int()? {
            0 => Part::Opened(Head {
                total: r.long()?,
                length: r.long()?,
                content: r.text()?.to_owned(),
                resolved: r.text()?.to_owned(),
            }),
            1 => {
                let bytes = r.bytes()?;
                if bytes.is_empty() || bytes.len() > 65536 {
                    return None;
                }
                Part::Chunk(bytes.to_vec())
            }
            2 => Part::End,
            3 => Part::Failed,
            4 => Part::Unsatisfiable(r.long()?),
            _ => return None,
        };
        r.finish()?;
        part
    };
    Some(
        i32::from(sender.blocking_send(part).is_ok())
            .to_be_bytes()
            .to_vec(),
    )
}

impl Relay {
    async fn open(&self, resource: &Resource, range: &Range) -> Result<Body, Option<i64>> {
        let (start, length) = match range {
            Range::Partial(start, end) => (*start, end.map_or(-1, |last| last - start + 1)),
            _ => (0, -1),
        };
        let id = NEXT.fetch_add(1, Ordering::Relaxed);
        let mut packet = id.to_be_bytes().to_vec();
        put_text(&mut packet, &resource.uri);
        packet.extend(start.to_be_bytes());
        packet.extend(length.to_be_bytes());
        let (tx, rx) = channel::channel(2);
        ACTIVE.lock().map_err(|_| None)?.insert(id, tx);
        let mut body = Body {
            id,
            rx,
            head: Head::default(),
            ended: false,
        };
        self.requests.try_send(packet).map_err(|_| None)?;
        body.head = match body.next().await {
            Some(Part::Opened(head)) if head.total >= -1 && head.length >= -1 => head,
            Some(Part::Unsatisfiable(total)) => return Err(Some(total)),
            _ => return Err(None),
        };
        Ok(body)
    }

    async fn select(
        &self,
        resource: &Resource,
        header: &str,
    ) -> Result<(Body, Option<i64>), Option<i64>> {
        let mut range = range::parse(header, -1).unwrap_or(Range::Full);
        let mut body = self.open(resource, &range).await?;
        if header
            .get(..7)
            .is_some_and(|s| s.eq_ignore_ascii_case("bytes=-"))
            && body.head.total >= 0
        {
            range = range::parse(header, body.head.total).unwrap_or(Range::Full);
            match range {
                Range::Unsatisfiable => return Err(Some(body.head.total)),
                Range::Partial(..) => {
                    drop(body);
                    body = self.open(resource, &range).await?;
                }
                _ => {}
            }
        }
        if let Range::Partial(first, _) = range {
            let meta = &body.head;
            match range::segment_status(first, meta.total, meta.length, &meta.content) {
                416 => return Err(Some(meta.total)),
                206 => return Ok((body, Some(first))),
                _ => {}
            }
            drop(body);
            body = self.open(resource, &Range::Full).await?;
        }
        Ok((body, None))
    }

    pub(super) async fn serve_source(
        &self,
        client: &mut TcpStream,
        resource: Resource,
        header: &str,
        head: bool,
    ) -> io::Result<()> {
        let (mut body, start) = match self.select(&resource, header).await {
            Ok(result) => result,
            Err(Some(total)) => return error(client, "416 Range Not Satisfiable", total).await,
            Err(None) => return error(client, "502 Bad Gateway", -1).await,
        };
        let mut prefix = Vec::new();
        if start.is_none() {
            while prefix.len() < 10 {
                match body.chunk().await {
                    Ok(Some(bytes)) => prefix.extend(bytes),
                    Ok(None) => break,
                    Err(_) => return error(client, "502 Bad Gateway", -1).await,
                }
            }
            if prefix.starts_with(b"#EXTM3U") || prefix.starts_with(b"\xef\xbb\xbf#EXTM3U") {
                let Some(data) = self.playlist(body, prefix, &resource).await else {
                    return error(client, "502 Bad Gateway", -1).await;
                };
                headers(client, "200 OK", data.len() as i64, Some(HLS), "").await?;
                if !head {
                    send(client, data.as_bytes()).await?
                }
                return Ok(());
            }
            if resource.manifest {
                return error(client, "502 Bad Gateway", -1).await;
            }
        }
        let content = mime(&body.head.content).unwrap_or_else(|| {
            if resource == self.root {
                &self.mime
            } else {
                mime_for(resource.extension().as_deref())
            }
        });
        let len = body.head.length;
        media_head(client, start, len, body.head.total, content).await?;
        if head {
            return Ok(());
        }
        let mut remaining = if len < 0 { i64::MAX } else { len };
        let mut next = Some(prefix);
        while remaining > 0 {
            let Some(data) = next else { break };
            let n = remaining.min(data.len() as i64) as usize;
            send(client, &data[..n]).await?;
            remaining -= n as i64;
            if remaining == 0 {
                break;
            }
            next = body.chunk().await?;
        }
        Ok(())
    }

    async fn playlist(
        &self,
        mut body: Body,
        mut bytes: Vec<u8>,
        resource: &Resource,
    ) -> Option<String> {
        while let Some(chunk) = body.chunk().await.ok()? {
            if bytes.len() + chunk.len() > MAX_PLAYLIST {
                return None;
            }
            bytes.extend(chunk);
        }
        let base = if body.head.resolved.is_empty() {
            &resource.uri
        } else {
            &body.head.resolved
        };
        let base = Url::parse(base).ok()?;
        let plan = super::super::manifest(std::str::from_utf8(&bytes).ok()?)?;
        let mut r = Reader(&plan);
        let mut text = String::new();
        loop {
            text.push_str(r.text()?);
            let role = r.int()?;
            if role == 0 {
                break;
            }
            let reference = r.text()?;
            if reference.is_empty()
                || reference.len() > 16384
                || reference.contains('\\')
                || reference.chars().any(char::is_control)
            {
                return None;
            }
            let mut url = base.join(reference).ok()?;
            if !matches!(url.scheme(), "http" | "https")
                || url.host_str().is_none()
                || !url.username().is_empty()
                || url.password().is_some()
                || base.scheme() == "https" && url.scheme() != "https"
            {
                return None;
            }
            url.set_fragment(None);
            let manifest = role == 2 || extension_for(url.as_str()).as_deref() == Some("m3u8");
            let resource = Resource {
                uri: url.into(),
                manifest,
            };
            let mut children = self.children.lock().ok()?;
            if !children.paths.contains_key(&resource) {
                if children.paths.len() >= 20000
                    || children.bytes + resource.uri.len() > crate::MAX_BYTES
                {
                    return None;
                }
                children.bytes += resource.uri.len();
                let mut path = format!("part-{}", children.paths.len());
                if let Some(ext) = resource.extension() {
                    path.push('.');
                    path.push_str(&ext)
                }
                children.routes.insert(path.clone(), resource.clone());
                children.paths.insert(resource.clone(), path);
            }
            text.push_str(&self.base);
            text.push('/');
            text.push_str(children.paths.get(&resource)?);
            if text.len() > crate::MAX_BYTES {
                return None;
            }
        }
        r.finish()?;
        Some(text)
    }
}
