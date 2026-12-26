//! Audio resumption on a V2 stream already authorized by the media client.
//! A checkpoint contains only hashes and a length, never a signed URL or raw ETag.
//! A Range request never forwards a previous server's validator to a redirect.
use crate::{
    network::stream_file::{drain_stream, FAILURE_TIMEOUT, FAILURE_TRANSPORT, FAILURE_WRITE},
    wire::Reader,
};
use ring::digest::{digest, Context, SHA256};
use std::{
    fs::{self, File, OpenOptions},
    io::{self, BufWriter, Read, Write},
    path::{Path, PathBuf},
};

#[derive(Debug, Copy, Clone, PartialEq)]
pub(super) enum Action {
    Replace,
    Append,
    Complete,
    Restart,
    Reject,
}

fn number(raw: &str) -> Option<i64> {
    if !raw.bytes().all(|b| b.is_ascii_digit()) {
        return None;
    }
    raw.parse().ok()
}

fn range(value: &str) -> Option<(i64, i64, i64)> {
    let (unit, spec) = value.split_once(' ')?;
    if !unit.eq_ignore_ascii_case("bytes") {
        return None;
    }
    let (segment, total) = spec.split_once('/')?;
    let (start, last) = segment.split_once('-')?;
    Some((number(start)?, number(last)?, number(total)?))
}

pub(super) fn decide(
    code: i32,
    offset: i64,
    total: i64,
    content_range: &str,
    length: i64,
    matched: bool,
) -> Action {
    match code {
        200 if content_range.is_empty()
            && length != 0
            && (total < 0 || length < 0 || total == length) =>
        {
            Action::Replace
        }
        206 => {
            if let Some((first, last, size)) = range(content_range) {
                if size > offset
                    && first == offset
                    && last == size - 1
                    && (length < 0 || length == size - offset)
                    && (total < 0 || size == total)
                {
                    if offset == 0 {
                        return Action::Replace;
                    }
                    if matched {
                        return Action::Append;
                    }
                }
            }
            if offset == 0 {
                Action::Reject
            } else {
                Action::Restart
            }
        }
        416 if offset > 0 => {
            if matched
                && offset == total
                && content_range.eq_ignore_ascii_case(&format!("bytes */{total}"))
            {
                Action::Complete
            } else {
                Action::Restart
            }
        }
        _ => Action::Reject,
    }
}

fn validator(url: &str, etag: &str) -> Option<[u8; 32]> {
    let value = etag.strip_prefix('"')?.strip_suffix('"')?;
    if value.is_empty() || !value.bytes().all(|b| b.is_ascii_graphic() && b != b'"') {
        return None;
    }
    let mut hash = Context::new(&SHA256);
    hash.update(url.as_bytes());
    hash.update(&[0]);
    hash.update(etag.as_bytes());
    hash.finish().as_ref().try_into().ok()
}

struct Target<'a> {
    file: &'a Path,
    marker: PathBuf,
    source: [u8; 32],
    expected: i64,
}

struct Checkpoint {
    offset: i64,
    total: i64,
    validator: [u8; 32],
}

impl Target<'_> {
    fn checkpoint(&self) -> Option<Checkpoint> {
        let part = fs::symlink_metadata(self.file).ok()?;
        let marker = fs::symlink_metadata(&self.marker).ok()?;
        if !part.is_file() || !marker.is_file() || marker.len() != 72 {
            return None;
        }
        let mut bytes = [0; 72];
        File::open(&self.marker).ok()?.read_exact(&mut bytes).ok()?;
        let total = i64::from_be_bytes(bytes[64..].try_into().ok()?);
        let offset = i64::try_from(part.len()).ok()?;
        if bytes[..32] != self.source
            || !(1..=total).contains(&offset)
            || self.expected >= 0 && total != self.expected
        {
            return None;
        }
        Some(Checkpoint {
            offset,
            total,
            validator: bytes[32..64].try_into().ok()?,
        })
    }

    fn reset(&self) -> io::Result<()> {
        for path in [self.marker.as_path(), self.file] {
            match fs::remove_file(path) {
                Err(error) if error.kind() != io::ErrorKind::NotFound => return Err(error),
                _ => {}
            }
        }
        Ok(())
    }

    fn replace(&self, version: Option<[u8; 32]>, total: i64) -> io::Result<File> {
        self.reset()?;
        let file = File::create_new(self.file)?;
        if let Some(hash) = version.filter(|_| total > 0) {
            let mut out = File::create_new(&self.marker)?;
            out.write_all(&self.source)?;
            out.write_all(&hash)?;
            out.write_all(&total.to_be_bytes())?;
            out.sync_all()?;
        }
        Ok(file)
    }

    fn receive(&self, mut r: Reader<'_>) -> Option<Outcome> {
        let handle = r.long()?;
        let offset = r.long()?;
        let code = r.int()?;
        let url = r.text()?;
        let etag = r.text()?;
        let range_header = r.text()?;
        let length = r.long()?;
        let encoding = r.text()?;
        r.finish()?;
        if offset < 0 || handle <= 0 || length < -1 {
            return None;
        }
        if !encoding.is_empty() && !encoding.eq_ignore_ascii_case("identity") {
            return Some(Outcome::Invalid);
        }
        let hash = validator(url, etag);
        let prior = (offset > 0).then(|| self.checkpoint()).flatten();
        let matched = prior
            .as_ref()
            .is_some_and(|p| p.offset == offset && hash == Some(p.validator));
        let expected = if code == 200 {
            self.expected
        } else {
            prior.as_ref().map_or(self.expected, |p| p.total)
        };
        let total = if expected >= 0 {
            expected
        } else if code == 206 {
            range(range_header).map_or(-1, |v| v.2)
        } else {
            length
        };
        let action = decide(code, offset, expected, range_header, length, matched);
        let (file, base) = match action {
            Action::Restart => {
                return Some(if self.reset().is_ok() {
                    Outcome::Restart
                } else {
                    Outcome::Storage
                })
            }
            Action::Reject => return Some(Outcome::Invalid),
            Action::Complete => return Some(Outcome::Complete),
            Action::Replace => (self.replace(hash, total), 0),
            Action::Append => (OpenOptions::new().append(true).open(self.file), offset),
        };
        let Ok(file) = file else {
            return Some(Outcome::Storage);
        };
        if file.metadata().ok()?.len() != base as u64 {
            return Some(Outcome::Storage);
        }
        let limit = (total >= 0).then_some((total - base) as u64);
        let writer = BufWriter::with_capacity(64 * 1024, file);
        let status = match drain_stream(handle, writer, limit, false, 150, None, true) {
            Ok((written, _)) if written > 0 && limit.is_none_or(|n| n == written) => {
                Outcome::Complete
            }
            Ok(_) => Outcome::Invalid,
            Err((FAILURE_TIMEOUT | FAILURE_TRANSPORT, _)) => Outcome::Network,
            Err((FAILURE_WRITE, _)) => Outcome::Storage,
            Err(_) => Outcome::Invalid,
        };
        if status != Outcome::Complete && self.checkpoint().is_none() && self.reset().is_err() {
            return Some(Outcome::Storage);
        }
        Some(status)
    }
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
    let target = Target {
        file,
        marker: PathBuf::from(format!("{raw}.resume.part")),
        source: digest(&SHA256, url.as_bytes()).as_ref().try_into().ok()?,
        expected,
    };
    match kind {
        851 => {
            r.finish()?;
            let offset = target.checkpoint().map_or(0, |p| p.offset);
            Some(offset.to_be_bytes().to_vec())
        }
        852 => Some((target.receive(r)? as i32).to_be_bytes().to_vec()),
        _ => None,
    }
}
