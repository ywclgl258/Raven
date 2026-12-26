//! RVNL v2 round two. Role order follows the connected socket, never a wire flag.
use super::{hub, receive, send, Error, Result, MAX_HANDSHAKE};
use crate::{put_int, put_text, security, wire::Reader};
use ring::digest::{Context, SHA256};

const ROUND_TWO: u8 = 8;

struct Session(i32);

impl Drop for Session {
    fn drop(&mut self) {
        security::run(775, &mut self.0.to_be_bytes());
    }
}

pub(super) fn transcript<const N: usize>(messages: [&[u8]; N]) -> ring::digest::Digest {
    let mut hash = Context::new(&SHA256);
    hash.update(&[2]);
    for part in messages {
        hash.update(&(part.len() as u32).to_be_bytes());
        hash.update(part);
    }
    hash.finish()
}

fn round_two(
    peer: i32,
    session: Session,
    identity: &str,
    first: &[u8],
    hello: &[u8],
    ack: &[u8],
) -> Result<Vec<u8>> {
    let connection = hub().peers.get(&peer).cloned().ok_or(Error::Closed)?;
    if connection
        .authenticated_ms
        .load(std::sync::atomic::Ordering::Acquire)
        != 0
    {
        return Err(Error::Protocol);
    }
    connection
        .protocol
        .lock()
        .map_err(|_| Error::Closed)?
        .begin_pairing(hello, ack)?;
    let mut packet = session.0.to_be_bytes().to_vec();
    put_text(&mut packet, identity);
    put_int(&mut packet, first.len() as i32);
    packet.extend(first);
    let reply = security::run(773, &mut packet).ok_or(Error::Protocol)?;
    let mut r = Reader(&reply);
    if r.int() != Some(1) {
        return Err(Error::Protocol);
    }
    let local = r.bytes().ok_or(Error::Protocol)?;
    let is_client = connection.parent == 0;
    if is_client {
        send(peer, ROUND_TWO, local)?;
    }
    let (kind, remote) = receive(peer, MAX_HANDSHAKE)?;
    if kind != ROUND_TWO || remote.len() != local.len() {
        return Err(Error::Protocol);
    }
    let hash = if is_client {
        transcript([hello, ack, local, &remote])
    } else {
        send(peer, ROUND_TWO, local)?;
        transcript([hello, ack, &remote, local])
    };

    packet.clear();
    put_int(&mut packet, session.0);
    put_int(&mut packet, remote.len() as i32);
    packet.extend(remote);
    let mut secret = security::run(774, &mut packet).ok_or(Error::Protocol)?;
    let keys = (|| {
        let mut r = Reader(&secret);
        if r.int() != Some(1) {
            return None;
        }
        security::lan_sync::derive_keys(hash.as_ref(), r.bytes()?, hash.as_ref(), "pin-jpake", true)
    })();
    security::zeroize_bytes(&mut secret);
    let mut keys = keys.ok_or(Error::Protocol)?;
    let completed = connection
        .protocol
        .lock()
        .map_err(|_| Error::Closed)
        .and_then(|mut state| state.finish_pairing());
    if let Err(error) = completed {
        security::zeroize_bytes(&mut keys);
        return Err(error);
    }
    Ok(keys)
}

/// Accepts an existing op 772 session. No intermediate keying material leaves Rust.
pub fn exchange(input: &[u8]) -> Option<Vec<u8>> {
    let mut r = Reader(input);
    let peer = r.int()?;
    let handle = r.int()?;
    let identity = r.text()?;
    let first = r.bytes()?;
    let hello = r.bytes()?;
    let ack = r.bytes()?;
    r.finish()?;
    let session = Session(handle);
    if !(1..=256).contains(&identity.len())
        || [first, hello, ack]
            .iter()
            .any(|v| v.is_empty() || v.len() > MAX_HANDSHAKE)
    {
        return None;
    }
    Some(
        match round_two(peer, session, identity, first, hello, ack) {
            Ok(mut keys) => {
                let mut out = Vec::with_capacity(4 + keys.len());
                put_int(&mut out, 0);
                out.extend_from_slice(&keys);
                security::zeroize_bytes(&mut keys);
                out
            }
            Err(e) => (e as i32).to_be_bytes().to_vec(),
        },
    )
}
