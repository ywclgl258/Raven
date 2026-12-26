//! RVNL v2 ordering for a single connected peer. Client and server are socket
//! roles, independent of which side sends the first snapshot.
use super::{hub, pairing::transcript, receive, send, Error, Result, MAX_HANDSHAKE};
use crate::security::{lan_sync::valid_device_id, zeroize_bytes};
use serde::Deserialize;

const ERROR: u8 = 7;
const CLIENT_PROOF: u8 = 3;
const SERVER_PROOF: u8 = 4;
const TAG_BYTES: usize = 32;

#[derive(Deserialize, PartialEq, Eq)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
enum Auth {
    PinJpake,
    TrustedEcdh,
}

#[derive(Deserialize, Clone, Copy)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub(super) enum Mode {
    Push,
    Pull,
    TwoWay,
    MediaTransfer,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Hello {
    protocol_version: i32,
    client_device_id: String,
    expected_server_device_id: Option<String>,
    sync_mode: Mode,
    auth_mode: Auth,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Ack {
    protocol_version: i32,
    server_device_id: String,
    auth_mode: Auth,
}

pub(super) enum State {
    // The original 800–806 transport also serves callers with host-managed
    // authentication. Only a fresh socket can enter the managed protocol.
    Fresh,
    Raw,
    Hello,
    Ack(Hello, Vec<u8>),
    Pairing(Mode, ring::digest::Digest),
    ClientRound(Mode),
    ServerRound(Mode),
    Deriving(Mode),
    ClientProof(Mode),
    ServerProof(Mode),
    CheckProof(Mode),
    Verified(Mode),
    ClientSnapshot(Mode),
    ServerSnapshot,
    PushAck,
    Catalog,
    Selection,
    BeginFile,
    Resume,
    Data,
    Done,
    Failed,
}

impl State {
    pub(super) fn begin_pairing(&mut self, hello: &[u8], ack: &[u8]) -> Result<()> {
        *self = match self {
            Self::Fresh | Self::Raw => Self::Raw,
            Self::Pairing(mode, hash) if hash.as_ref() == transcript([hello, ack]).as_ref() => {
                Self::ClientRound(*mode)
            }
            _ => return Err(Error::Protocol),
        };
        Ok(())
    }

    pub(super) fn finish_pairing(&mut self) -> Result<()> {
        *self = match self {
            Self::Raw => Self::Raw,
            Self::Deriving(mode) => Self::ClientProof(*mode),
            _ => return Err(Error::Protocol),
        };
        Ok(())
    }

    pub(super) fn activate(&mut self) -> Result<()> {
        *self = match self {
            Self::Fresh | Self::Raw => Self::Raw,
            Self::Verified(mode) => match mode {
                Mode::Pull => Self::ServerSnapshot,
                Mode::Push | Mode::TwoWay => Self::ClientSnapshot(*mode),
                Mode::MediaTransfer => Self::Catalog,
            },
            _ => return Err(Error::Auth),
        };
        Ok(())
    }

    pub(super) fn frame(
        &mut self,
        local_client: bool,
        sending: bool,
        kind: u8,
        payload: &[u8],
    ) -> Result<()> {
        let from_client = local_client == sending;
        *self = match (&*self, from_client, kind) {
            (Self::Fresh | Self::Raw, _, _) => Self::Raw,
            (_, _, ERROR) if payload.len() <= MAX_HANDSHAKE => Self::Failed,
            (Self::Hello, true, 1) => {
                let hello: Hello = serde_json::from_slice(payload).map_err(|_| Error::Protocol)?;
                if hello.protocol_version != 2 || !valid_device_id(&hello.client_device_id) {
                    return Err(Error::Protocol);
                }
                Self::Ack(hello, payload.to_vec())
            }
            (Self::Ack(hello, raw), false, 2) => {
                let ack: Ack = serde_json::from_slice(payload).map_err(|_| Error::Protocol)?;
                if ack.protocol_version != 2
                    || ack.auth_mode != hello.auth_mode
                    || !valid_device_id(&ack.server_device_id)
                    || ack.server_device_id == hello.client_device_id
                {
                    return Err(Error::Protocol);
                }
                if hello
                    .expected_server_device_id
                    .as_ref()
                    .is_some_and(|id| *id != ack.server_device_id)
                {
                    return Err(Error::Auth);
                }
                match hello.auth_mode {
                    Auth::PinJpake => Self::Pairing(hello.sync_mode, transcript([raw, payload])),
                    Auth::TrustedEcdh => Self::ClientProof(hello.sync_mode),
                }
            }
            (Self::ClientRound(mode), true, 8) => Self::ServerRound(*mode),
            (Self::ServerRound(mode), false, 8) => Self::Deriving(*mode),
            (_, _, CLIENT_PROOF | SERVER_PROOF) if sending && payload.len() != TAG_BYTES => {
                return Err(Error::Protocol);
            }
            (Self::ClientProof(mode), true, CLIENT_PROOF) if sending => Self::ServerProof(*mode),
            (Self::ServerProof(mode), false, SERVER_PROOF) if sending => Self::Verified(*mode),
            (Self::ClientProof(mode), true, CLIENT_PROOF)
            | (Self::ServerProof(mode), false, SERVER_PROOF) => Self::CheckProof(*mode),
            (Self::ClientSnapshot(Mode::TwoWay), true, 5) => Self::ServerSnapshot,
            (Self::ClientSnapshot(Mode::Push), true, 5) => Self::PushAck,
            (Self::ServerSnapshot, false, 5) | (Self::PushAck, false, 6) => Self::Done,
            // Frame 8 is reused for the encrypted catalog only after authentication.
            (Self::Catalog, false, 8) => Self::Selection,
            (Self::Selection, true, 9) => Self::BeginFile,
            (Self::BeginFile, false, 10) => Self::Resume,
            (Self::Resume, true, 11) | (Self::Data, false, 12) => Self::Data,
            // A resumed file may already be complete and need zero DATA frames.
            (Self::Data, true, 13) => Self::BeginFile,
            _ => return Err(Error::Protocol),
        };
        Ok(())
    }
}

pub(super) fn begin(id: i32) -> Result<()> {
    let peer = hub().peers.get(&id).cloned().ok_or(Error::Closed)?;
    let mut state = peer.protocol.lock().map_err(|_| Error::Closed)?;
    if !matches!(*state, State::Fresh) {
        return Err(Error::Protocol);
    }
    *state = State::Hello;
    Ok(())
}

// The server must let the host consume the one-time code and persist optional
// trust before it sends AUTH_OK. No socket lock is held during these callbacks.
pub(super) fn confirm(id: i32, client_tag: &[u8], server_tag: &[u8]) -> Result<Option<Vec<u8>>> {
    let peer = hub().peers.get(&id).cloned().ok_or(Error::Closed)?;
    if client_tag.len() != TAG_BYTES
        || server_tag.len() != TAG_BYTES
        || !matches!(
            *peer.protocol.lock().map_err(|_| Error::Closed)?,
            State::ClientProof(_)
        )
    {
        return Err(Error::Protocol);
    }
    let client = peer.parent == 0;
    let expected = if client {
        send(id, CLIENT_PROOF, client_tag)?;
        server_tag
    } else {
        client_tag
    };
    let (kind, mut received) = receive(id, MAX_HANDSHAKE)?;
    if kind == ERROR {
        return Ok(Some(received));
    }
    #[allow(deprecated)]
    let valid = ring::constant_time::verify_slices_are_equal(expected, &received).is_ok();
    zeroize_bytes(&mut received);
    let mut state = peer.protocol.lock().map_err(|_| Error::Closed)?;
    let State::CheckProof(mode) = *state else {
        return Err(Error::Protocol);
    };
    if !valid {
        *state = State::Failed;
        return Err(Error::Auth);
    }
    *state = if client {
        State::Verified(mode)
    } else {
        State::ServerProof(mode)
    };
    Ok(None)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::lansync::{authenticated, connect, poll_event, run, start, stop};
    use std::{net::Ipv4Addr, thread};

    const HELLO: &[u8] = br#"{"protocolVersion":2,"clientDeviceId":"phone","expectedServerDeviceId":"tablet","authMode":"TRUSTED_ECDH","syncMode":"PUSH"}"#;
    const ACK: &[u8] =
        br#"{"protocolVersion":2,"serverDeviceId":"tablet","authMode":"TRUSTED_ECDH"}"#;

    #[test]
    fn rejects_wrong_identity_auth_mode_and_unbound_pairing_rounds() {
        let mut state = State::Hello;
        assert_eq!(state.frame(false, true, 1, HELLO), Err(Error::Protocol));
        state.frame(false, false, 1, HELLO).unwrap();
        let wrong = br#"{"protocolVersion":2,"serverDeviceId":"other","authMode":"TRUSTED_ECDH"}"#;
        assert_eq!(state.frame(false, true, 2, wrong), Err(Error::Auth));
        let pin_ack = br#"{"protocolVersion":2,"serverDeviceId":"tablet","authMode":"PIN_JPAKE"}"#;
        assert_eq!(state.frame(false, true, 2, pin_ack), Err(Error::Protocol));
        let pin = br#"{"protocolVersion":2,"clientDeviceId":"phone","authMode":"PIN_JPAKE","syncMode":"TWO_WAY"}"#;
        let mut state = State::Hello;
        state.frame(true, true, 1, pin).unwrap();
        state.frame(true, false, 2, pin_ack).unwrap();
        assert_eq!(state.frame(true, true, 8, b""), Err(Error::Protocol));
        assert_eq!(state.begin_pairing(HELLO, pin_ack), Err(Error::Protocol));
        state.begin_pairing(pin, pin_ack).unwrap();
        assert_eq!(state.frame(true, false, 8, b""), Err(Error::Protocol));
        state.frame(true, true, 8, b"first").unwrap();
        state.frame(true, false, 8, b"second").unwrap();
        assert_eq!(state.activate(), Err(Error::Auth));
        assert_eq!(state.frame(true, true, 3, &[0; 32]), Err(Error::Protocol));
        state.finish_pairing().unwrap();
        state.frame(true, true, 3, &[0; 32]).unwrap();
        state.frame(true, false, 4, &[1; 32]).unwrap();
        assert_eq!(state.activate(), Err(Error::Auth));
    }

    #[test]
    fn media_requires_catalog_selection_and_resume_before_data_or_commit() {
        let mut state = State::Verified(Mode::MediaTransfer);
        state.activate().unwrap();
        assert_eq!(state.frame(true, false, 5, b""), Err(Error::Protocol));
        state.frame(true, false, 8, b"catalog").unwrap();
        state.frame(true, true, 9, b"selection").unwrap();
        for chunks in [0, 2] {
            state.frame(true, false, 10, b"header").unwrap();
            assert_eq!(state.frame(true, false, 12, b""), Err(Error::Protocol));
            state.frame(true, true, 11, b"resume").unwrap();
            for _ in 0..chunks {
                state.frame(true, false, 12, b"chunk").unwrap();
            }
            state.frame(true, true, 13, b"commit").unwrap();
        }
    }

    fn open(listener: i32, port: u16) -> (i32, i32) {
        let client = connect(Ipv4Addr::LOCALHOST, port, true).unwrap();
        let (server, _) = poll_event(listener).unwrap();
        for id in [client, server] {
            assert_eq!(run(816, &id.to_be_bytes()).unwrap(), [0; 4]);
            assert_eq!(begin(id), Err(Error::Protocol));
            assert_eq!(authenticated(id, 5000), Err(Error::Auth));
        }
        send(client, 1, HELLO).unwrap();
        receive(server, MAX_HANDSHAKE).unwrap();
        send(server, 2, ACK).unwrap();
        receive(client, MAX_HANDSHAKE).unwrap();
        (client, server)
    }

    #[test]
    fn stopping_the_listener_interrupts_confirmation_and_releases_the_port() {
        let (listener, port) = start(0, true, 1, 5000).unwrap();
        let (client, server) = open(listener, port);
        let pending = thread::spawn(move || confirm(client, &[1; 32], &[2; 32]));
        assert_eq!(confirm(server, &[1; 32], &[2; 32]), Ok(None));
        stop(listener).unwrap();
        assert!(matches!(
            pending.join().unwrap(),
            Err(Error::Transport | Error::Closed)
        ));
        assert_eq!(authenticated(server, 5000), Err(Error::Closed));
        let (rebound, _) = start(port, true, 1, 5000).unwrap();
        stop(rebound).unwrap();
    }

    #[test]
    fn loopback_confirms_both_roles_before_one_push_and_propagates_rejection() {
        let (listener, port) = start(0, true, 1, 5000).unwrap();
        let (client, server) = open(listener, port);
        let request = thread::spawn(move || confirm(client, &[1; 32], &[2; 32]));
        assert_eq!(confirm(server, &[1; 32], &[2; 32]), Ok(None));
        assert_eq!(authenticated(server, 5000), Err(Error::Auth));
        send(server, SERVER_PROOF, &[2; 32]).unwrap();
        assert_eq!(request.join().unwrap(), Ok(None));
        for id in [client, server] {
            authenticated(id, 5000).unwrap();
        }
        assert_eq!(send(server, 6, b"early"), Err(Error::Protocol));
        send(client, 5, b"snapshot").unwrap();
        receive(server, 32).unwrap();
        send(server, 6, b"done").unwrap();
        receive(client, 32).unwrap();
        assert_eq!(send(client, 5, b"repeat"), Err(Error::Protocol));
        stop(client).unwrap();
        stop(server).unwrap();

        let (client, server) = open(listener, port);
        let request = thread::spawn(move || confirm(client, &[9; 32], &[2; 32]));
        assert_eq!(confirm(server, &[1; 32], &[2; 32]), Err(Error::Auth));
        assert_eq!(send(server, SERVER_PROOF, &[2; 32]), Err(Error::Protocol));
        send(server, ERROR, b"denied").unwrap();
        assert_eq!(request.join().unwrap(), Ok(Some(b"denied".to_vec())));
        assert_eq!(authenticated(client, 5000), Err(Error::Auth));
        stop(client).unwrap();
        stop(listener).unwrap();
    }
}
