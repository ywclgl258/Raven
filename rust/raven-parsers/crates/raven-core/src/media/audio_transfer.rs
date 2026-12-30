//! Audio resumption on a V2 stream already authorized by the media client.
//! A checkpoint contains only hashes and a length, never a signed URL or raw ETag.
//! A Range request never forwards a previous server's validator to a redirect.
use crate::{
    network::stream_file::{drain_stream, FAILURE_TIMEOUT, FAILURE_TRANSPORT, FAILURE_WRITE},
    wire::Reader,
};
use raven_transfer::{Plan, ResponseHead, Target};
use std::{io::Write, path::Path};

fn receive(target: &Target, mut r: Reader<'_>) -> Option<Outcome> {
    let handle = r.long()?;
    let offset = r.long()?;
    let head = ResponseHead {
        code: r.int()?,
        url: r.text()?,
        etag: r.text()?,
        content_range: r.text()?,
        length: r.long()?,
        encoding: r.text()?,
    };
    r.finish()?;
    if offset < 0 || handle <= 0 || head.length < -1 {
        return None;
    }
    let mut body = match target.accept(offset, head) {
        Ok(Plan::Write(body)) => body,
        Ok(Plan::Complete(_)) => return Some(Outcome::Complete),
        Ok(Plan::Restart) => return Some(Outcome::Restart),
        Ok(Plan::Invalid) => return Some(Outcome::Invalid),
        Err(_) => return Some(Outcome::Storage),
    };
    let limit = body.remaining();
    let result = drain_stream(handle, &mut body, limit, false, 150, None, true);
    let status = match result {
        Ok(_) => match body.finish() {
            Ok(Some(_)) => Outcome::Complete,
            Ok(None) => Outcome::Invalid,
            Err(_) => Outcome::Storage,
        },
        Err((code, _)) => {
            if code == FAILURE_WRITE || body.flush().is_err() {
                Outcome::Storage
            } else if matches!(code, FAILURE_TIMEOUT | FAILURE_TRANSPORT) {
                Outcome::Network
            } else {
                Outcome::Invalid
            }
        }
    };
    if status != Outcome::Complete && target.offset() == 0 && target.reset().is_err() {
        return Some(Outcome::Storage);
    }
    Some(status)
}

#[derive(Clone, Copy, PartialEq)]
enum Outcome {
    Complete = 0,
    Restart = 1,
    Invalid = 2,
    Storage = 3,
    Network = 4,
}

pub(super) fn run(kind: i32, mut r: Reader<'_>) -> Option<Vec<u8>> {
    let raw = r.text()?;
    let file = Path::new(raw);
    let url = r.text()?;
    let expected = r.long()?;
    if !file.is_absolute() || !raw.ends_with(".part") || url.is_empty() || expected < -1 {
        return None;
    }
    let target = Target::new(file, url, expected);
    match kind {
        851 => {
            r.finish()?;
            Some(target.offset().to_be_bytes().to_vec())
        }
        852 => Some((receive(&target, r)? as i32).to_be_bytes().to_vec()),
        _ => None,
    }
}
