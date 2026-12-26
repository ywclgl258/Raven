//! RVNL v2 snapshot envelopes. Only validated frame types or a bounded
//! plaintext snapshot cross back into the host after authentication.
use super::{receive, require_authenticated, send, Error, Result, MAX_FRAME, MAX_HANDSHAKE};
use crate::{
    security::{
        lan_sync::{compress, decompress, valid_device_id, FrameKey, IV_BYTES},
        zeroize_bytes,
    },
    MAX_BYTES,
};
use base64::{engine::general_purpose::STANDARD, Engine};
use ring::rand::{SecureRandom, SystemRandom};
use serde::{Deserialize, Serialize};
use std::borrow::Cow;

const SNAPSHOT: u8 = 5;
#[derive(Deserialize, Serialize)]
struct Envelope<'a> {
    #[serde(rename = "ivBase64", borrow)]
    iv: Cow<'a, str>,
    #[serde(rename = "ciphertextBase64", borrow)]
    ciphertext: Cow<'a, str>,
}

fn session(
    id: i32,
    key: &[u8],
    client: &str,
    server: &str,
    sequence: i32,
) -> Result<(FrameKey, String)> {
    require_authenticated(id)?;
    if !valid_device_id(client) || !valid_device_id(server) || !(1..=2).contains(&sequence) {
        return Err(Error::Protocol);
    }
    Ok((
        FrameKey::new(key).ok_or(Error::Auth)?,
        format!("2|{SNAPSHOT}|{sequence}|{client}|{server}"),
    ))
}

pub(super) fn send_snapshot(
    id: i32,
    key: &[u8],
    client: &str,
    server: &str,
    sequence: i32,
    json: &[u8],
) -> Result<()> {
    let (key, aad) = session(id, key, client, server, sequence)?;
    if json.len() > MAX_BYTES {
        return Err(Error::Oversize);
    }
    let mut iv = [0; IV_BYTES];
    SystemRandom::new()
        .fill(&mut iv)
        .map_err(|_| Error::Transport)?;
    let mut buffer = compress(json)?;
    let tag = key
        .seal(&iv, aad.as_bytes(), &mut buffer)
        .ok_or(Error::Auth)?;
    buffer.extend_from_slice(tag.as_ref());
    if buffer.len().div_ceil(3) * 4 > MAX_FRAME {
        return Err(Error::Oversize);
    }
    let raw = serde_json::to_vec(&Envelope {
        iv: STANDARD.encode(iv).into(),
        ciphertext: STANDARD.encode(buffer).into(),
    })
    .map_err(|_| Error::Protocol)?;
    send(id, SNAPSHOT, &raw)
}

pub(super) fn receive_snapshot(
    id: i32,
    key: &[u8],
    client: &str,
    server: &str,
    sequence: i32,
) -> Result<(u8, Vec<u8>)> {
    let (key, aad) = session(id, key, client, server, sequence)?;
    let (kind, raw) = receive(id, MAX_FRAME)?;
    if kind != SNAPSHOT {
        return if raw.len() <= MAX_HANDSHAKE {
            Ok((kind, raw))
        } else {
            Err(Error::Oversize)
        };
    }
    let envelope: Envelope = serde_json::from_slice(&raw).map_err(|_| Error::Protocol)?;
    if envelope.iv.len() != 16 {
        return Err(Error::Protocol);
    }
    let iv = STANDARD
        .decode(envelope.iv.as_bytes())
        .map_err(|_| Error::Protocol)?;
    let mut buffer = STANDARD
        .decode(envelope.ciphertext.as_bytes())
        .map_err(|_| Error::Protocol)?;
    drop(envelope);
    drop(raw);
    let compressed = key
        .open(&iv, aad.as_bytes(), &mut buffer)
        .ok_or(Error::Auth)?;
    let plain = decompress(compressed, MAX_BYTES);
    zeroize_bytes(&mut buffer);
    Ok((kind, plain.map_err(|_| Error::Oversize)?))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::lansync::{authenticated, connect, poll_event, start, stop};
    use std::net::Ipv4Addr;

    #[test]
    fn snapshot_requires_authenticated_transport_and_binds_sequence() {
        let (listener, port) = start(0, true, 1, 12000).unwrap();
        let client = connect(Ipv4Addr::LOCALHOST, port, true).unwrap();
        let (server, _) = poll_event(listener).unwrap();
        let secret = [53; 32];
        let json = br#"{"version":1}"#;
        let push = || send_snapshot(client, &secret, "a", "b", 1, json);
        let pull = |seq| receive_snapshot(server, &secret, "a", "b", seq);
        assert_eq!(push(), Err(Error::Auth));
        authenticated(client, 25000).unwrap();
        authenticated(server, 25000).unwrap();
        push().unwrap();
        assert_eq!(pull(2), Err(Error::Auth));
        push().unwrap();
        assert_eq!(pull(1).unwrap(), (5, json.to_vec()));
        send(client, 7, b"rejected").unwrap();
        assert_eq!(pull(1).unwrap(), (7, b"rejected".to_vec()));
        for handle in [client, server, listener] {
            stop(handle).unwrap();
        }
    }
}
