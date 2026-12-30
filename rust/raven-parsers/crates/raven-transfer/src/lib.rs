//! HTTP representation checks and durable byte ranges shared by both Rust transports.
//! Checkpoints contain digests and lengths only. Never forward a validator to a redirect.
use ring::digest::{digest, Context, SHA256};
use std::{
    fs::{self, File, OpenOptions},
    io::{self, BufWriter, Read, Write},
    path::{Path, PathBuf},
};

pub const MAX_NAME_BYTES: usize = 4096;

pub fn valid_name(name: &str) -> bool {
    !name.trim().is_empty()
        && name.len() <= MAX_NAME_BYTES
        && !(name
            .get(..7)
            .is_some_and(|prefix| prefix.eq_ignore_ascii_case(".raven-"))
            && name
                .get(name.len().saturating_sub(5)..)
                .is_some_and(|suffix| suffix.eq_ignore_ascii_case(".part")))
        && !name.contains(['/', '\\', '\0', ':'])
        && !matches!(name, "." | "..")
        && !name.eq_ignore_ascii_case("raven-download.json")
}

#[derive(Debug, Copy, Clone, PartialEq)]
enum Action {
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

fn decide(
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

/// The response URL is the final URL, after all redirects.
pub struct ResponseHead<'a> {
    pub code: i32,
    pub url: &'a str,
    pub etag: &'a str,
    pub content_range: &'a str,
    pub length: i64,
    pub encoding: &'a str,
}

pub struct Target {
    part: PathBuf,
    marker: PathBuf,
    source: [u8; 32],
    expected: i64,
}

struct Checkpoint {
    total: i64,
    offset: i64,
    version: [u8; 32],
    digest: [u8; 32],
}

pub enum Plan {
    Write(Box<Body>),
    Complete(Receipt),
    Restart,
    Invalid,
}

pub struct Receipt {
    pub bytes: u64,
    pub sha256: [u8; 32],
}

fn remove(path: &Path) -> io::Result<()> {
    match fs::remove_file(path) {
        Err(e) if e.kind() != io::ErrorKind::NotFound => Err(e),
        _ => Ok(()),
    }
}

impl Target {
    pub fn new(part: &Path, source: &str, expected: i64) -> Self {
        let mut marker = part.as_os_str().to_owned();
        marker.push(".resume.part");
        Self {
            part: part.to_owned(),
            marker: marker.into(),
            source: digest(&SHA256, source.as_bytes())
                .as_ref()
                .try_into()
                .expect("SHA-256"),
            expected,
        }
    }

    fn checkpoint(&self) -> Option<Checkpoint> {
        let part = fs::symlink_metadata(&self.part).ok()?;
        let marker = fs::symlink_metadata(&self.marker).ok()?;
        // A legacy 72-byte checkpoint cannot attest the local prefix. Re-fetch it in full.
        if !part.is_file() || !marker.is_file() || marker.len() != 112 {
            return None;
        }
        let mut bytes = [0; 112];
        File::open(&self.marker).ok()?.read_exact(&mut bytes).ok()?;
        let total = i64::from_be_bytes(bytes[64..72].try_into().ok()?);
        let offset = i64::from_be_bytes(bytes[72..80].try_into().ok()?);
        if bytes[..32] != self.source
            || !(1..=total).contains(&offset)
            || part.len() < offset as u64
            || (self.expected >= 0 && total != self.expected)
        {
            return None;
        }
        Some(Checkpoint {
            offset,
            total,
            version: bytes[32..64].try_into().ok()?,
            digest: bytes[80..].try_into().ok()?,
        })
    }

    pub fn offset(&self) -> i64 {
        self.checkpoint().map_or(0, |p| p.offset)
    }

    pub fn clear_checkpoint(&self) -> io::Result<()> {
        remove(&self.marker.with_extension("new.part"))?;
        remove(&self.marker)
    }

    pub fn reset(&self) -> io::Result<()> {
        self.clear_checkpoint()?;
        remove(&self.part)
    }

    fn restart(&self) -> io::Result<Plan> {
        self.reset()?;
        Ok(Plan::Restart)
    }

    pub fn accept(&self, offset: i64, head: ResponseHead<'_>) -> io::Result<Plan> {
        if offset < 0
            || head.length < -1
            || self.expected < -1
            || (!head.encoding.is_empty() && !head.encoding.eq_ignore_ascii_case("identity"))
        {
            return Ok(Plan::Invalid);
        }
        let version = validator(head.url, head.etag);
        let prior = (offset > 0).then(|| self.checkpoint()).flatten();
        let matched = prior
            .as_ref()
            .is_some_and(|p| p.offset == offset && version == Some(p.version));
        let expected = if head.code == 200 {
            self.expected
        } else {
            prior.as_ref().map_or(self.expected, |p| p.total)
        };
        let total = if expected >= 0 {
            expected
        } else if head.code == 206 {
            range(head.content_range).map_or(-1, |v| v.2)
        } else {
            head.length
        };
        let mut hash = Context::new(&SHA256);
        let action = decide(
            head.code,
            offset,
            expected,
            head.content_range,
            head.length,
            matched,
        );
        let (file, base) = match action {
            Action::Restart => return self.restart(),
            Action::Reject => return Ok(Plan::Invalid),
            Action::Replace => {
                self.reset()?;
                (File::create_new(&self.part)?, 0)
            }
            Action::Append | Action::Complete => {
                let Some(prior) = prior else {
                    return self.restart();
                };
                let mut file = OpenOptions::new().read(true).write(true).open(&self.part)?;
                let mut remaining = offset as u64;
                let mut buffer = [0u8; 64 * 1024];
                while remaining > 0 {
                    let len = remaining.min(buffer.len() as u64) as usize;
                    file.read_exact(&mut buffer[..len])?;
                    hash.update(&buffer[..len]);
                    remaining -= len as u64;
                }
                if hash.clone().finish().as_ref() != prior.digest {
                    drop(file);
                    return self.restart();
                }
                // Bytes written after the last durable checkpoint may be torn.
                file.set_len(offset as u64)?;
                if action == Action::Complete {
                    file.sync_all()?;
                    return Ok(Plan::Complete(Receipt {
                        bytes: offset as u64,
                        sha256: prior.digest,
                    }));
                }
                (file, offset as u64)
            }
        };
        Ok(Plan::Write(Box::new(Body {
            file: BufWriter::with_capacity(64 * 1024, file),
            marker: self.marker.clone(),
            source: self.source,
            version: version.filter(|_| total > 0),
            hash,
            written: base,
            saved: base,
            total: u64::try_from(total).ok(),
        })))
    }
}

/// A checkpoint becomes visible only after its prefix has reached storage.
pub struct Body {
    file: BufWriter<File>,
    marker: PathBuf,
    source: [u8; 32],
    version: Option<[u8; 32]>,
    hash: Context,
    written: u64,
    saved: u64,
    total: Option<u64>,
}

impl Body {
    pub fn remaining(&self) -> Option<u64> {
        self.total.map(|n| n - self.written)
    }

    pub fn finish(mut self) -> io::Result<Option<Receipt>> {
        self.flush()?;
        if self.written == 0 || self.remaining().is_some_and(|n| n != 0) {
            return Ok(None);
        }
        Ok(Some(Receipt {
            bytes: self.written,
            sha256: self.hash.finish().as_ref().try_into().expect("SHA-256"),
        }))
    }
}

impl Write for Body {
    fn write(&mut self, bytes: &[u8]) -> io::Result<usize> {
        if self.remaining().is_some_and(|n| n < bytes.len() as u64) {
            return Err(io::Error::new(
                io::ErrorKind::InvalidData,
                "Response exceeds range",
            ));
        }
        let count = self.file.write(bytes)?;
        self.hash.update(&bytes[..count]);
        self.written += count as u64;
        if self.version.is_some() && (self.saved == 0 || self.written - self.saved >= 1024 * 1024) {
            self.flush()?;
        }
        Ok(count)
    }

    fn flush(&mut self) -> io::Result<()> {
        if self.saved == self.written {
            return Ok(());
        }
        self.file.flush()?;
        self.file.get_ref().sync_data()?;
        if let (Some(version), Some(total)) = (self.version, self.total) {
            let temp = self.marker.with_extension("new.part");
            remove(&temp)?;
            let mut out = File::create_new(&temp)?;
            out.write_all(&self.source)?;
            out.write_all(&version)?;
            out.write_all(&total.to_be_bytes())?;
            out.write_all(&self.written.to_be_bytes())?;
            out.write_all(self.hash.clone().finish().as_ref())?;
            out.sync_all()?;
            drop(out);
            fs::rename(temp, &self.marker)?;
        }
        self.saved = self.written;
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    #[test]
    fn resume_requires_same_object_and_contiguous_bytes() {
        use super::{decide, Action};
        for (status, range, length, matched, expected) in [
            (206, "bytes 3-7/8", 5, true, Action::Append),
            (206, "bytes 3-7/8", 5, false, Action::Restart),
            (206, "bytes 2-7/8", 6, true, Action::Restart),
            (206, "bytes 3-8/9", 6, true, Action::Restart),
            (206, "bytes 3-7/8", 4, true, Action::Restart),
            (206, "bytes 3-4/8", 2, true, Action::Restart),
            (416, "bytes */8", 0, true, Action::Restart),
            (200, "", 8, false, Action::Replace),
            (200, "", 7, true, Action::Reject),
            (403, "", 0, true, Action::Reject),
        ] {
            assert_eq!(decide(status, 3, 8, range, length, matched), expected);
        }
        assert_eq!(decide(416, 8, 8, "bytes */8", 0, true), Action::Complete);
        assert_eq!(decide(416, 8, 8, "bytes */8", 0, false), Action::Restart);
        assert_eq!(decide(206, 0, 8, "bytes 2-7/8", 6, true), Action::Reject);
    }
}
