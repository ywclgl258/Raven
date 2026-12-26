//! Authenticated RVNL media packages. Paths come from the host's export and
//! staging directories, never from the remote offer. No chunk crosses the FFI.
use super::{receive, require_authenticated, send, Error, Result};
use crate::security::lan_sync::{valid_device_id, FrameKey, GCM_TAG_BYTES, IV_BYTES};
use ring::{
    digest::{Context, SHA256},
    rand::{SecureRandom, SystemRandom},
};
use std::{
    fmt::Write as _,
    fs::{self, File, OpenOptions},
    io::{self, Read, Seek, SeekFrom, Write},
    path::{Path, PathBuf},
};

const MAX_SIZE: u64 = 64 << 30;
const CHUNK: usize = 1 << 20;
const OFFSET: usize = 8;
const OVERHEAD: usize = IV_BYTES + GCM_TAG_BYTES;
const FRAME_ERROR: u8 = 7;
const RESUME: u8 = 11;
const DATA: u8 = 12;

fn regular(path: &Path) -> Result<Option<u64>> {
    match fs::symlink_metadata(path) {
        Ok(meta) if meta.is_file() => Ok(Some(meta.len())),
        Ok(_) => Err(Error::Validation),
        Err(e) if e.kind() == io::ErrorKind::NotFound => Ok(None),
        Err(e) => Err(e.into()),
    }
}

fn digest(id: i32, input: &mut File, size: u64) -> Result<String> {
    input.rewind()?;
    let mut hash = Context::new(&SHA256);
    let mut buffer = vec![0; CHUNK];
    let mut remaining = size;
    while remaining > 0 {
        require_authenticated(id)?;
        let n = remaining.min(CHUNK as u64) as usize;
        input.read_exact(&mut buffer[..n])?;
        hash.update(&buffer[..n]);
        remaining -= n as u64;
    }
    if input.metadata()?.len() != size {
        return Err(Error::Validation);
    }
    let mut hex = String::with_capacity(64);
    for byte in hash.finish().as_ref() {
        let _ = write!(hex, "{byte:02x}");
    }
    Ok(hex)
}

struct Channel<'a> {
    id: i32,
    key: FrameKey,
    client: &'a str,
    server: &'a str,
    sequence: i32,
    random: SystemRandom,
}

impl Channel<'_> {
    fn aad(&mut self, kind: u8) -> Result<String> {
        self.sequence = self.sequence.checked_add(1).ok_or(Error::Protocol)?;
        Ok(format!(
            "2|{kind}|{}|{}|{}",
            self.sequence, self.client, self.server
        ))
    }

    // Reserve IV_BYTES at the front so sealing, tagging and sending share one buffer.
    fn write(&mut self, kind: u8, frame: &mut Vec<u8>) -> Result<()> {
        let aad = self.aad(kind)?;
        let (iv, plain) = frame.split_at_mut(IV_BYTES);
        self.random.fill(iv).map_err(|_| Error::Auth)?;
        let tag = self
            .key
            .seal(iv, aad.as_bytes(), plain)
            .ok_or(Error::Auth)?;
        frame.extend_from_slice(tag.as_ref());
        send(self.id, kind, frame)
    }

    fn read(&mut self, expected: u8, limit: usize) -> Result<Vec<u8>> {
        let (kind, mut frame) = receive(self.id, limit + OVERHEAD)?;
        if kind == FRAME_ERROR {
            return Err(Error::Interrupted);
        }
        if kind != expected || frame.len() < OVERHEAD {
            return Err(Error::Validation);
        }
        let aad = self.aad(kind)?;
        let (iv, sealed) = frame.split_at_mut(IV_BYTES);
        self.key
            .open(iv, aad.as_bytes(), sealed)
            .ok_or(Error::Auth)?;
        frame.truncate(frame.len() - GCM_TAG_BYTES);
        Ok(frame)
    }

    fn export(&mut self, path: &Path, size: u64) -> Result<()> {
        if regular(path)? != Some(size) {
            return Err(Error::Validation);
        }
        let mut file = File::open(path)?;
        let resume = self.read(RESUME, 8192)?;
        let mut offset: u64 =
            serde_json::from_slice(&resume[IV_BYTES..]).map_err(|_| Error::Validation)?;
        if offset > size || (offset != size && !offset.is_multiple_of(CHUNK as u64)) {
            return Err(Error::Validation);
        }
        file.seek(SeekFrom::Start(offset))?;
        let mut frame = Vec::with_capacity(OVERHEAD + OFFSET + CHUNK);
        while offset < size {
            let n = (size - offset).min(CHUNK as u64) as usize;
            frame.resize(IV_BYTES + OFFSET + n, 0);
            frame[IV_BYTES..IV_BYTES + OFFSET].copy_from_slice(&offset.to_be_bytes());
            file.read_exact(&mut frame[IV_BYTES + OFFSET..])?;
            self.write(DATA, &mut frame)?;
            offset += n as u64;
        }
        Ok(())
    }

    fn import(&mut self, path: &Path, size: u64, sha256: &str, tag: &str) -> Result<()> {
        let mut name = path.as_os_str().to_owned();
        name.push(".sha256");
        let sidecar = PathBuf::from(name);
        let same = regular(&sidecar)? == Some(64) && fs::read(&sidecar)? == tag.as_bytes();
        let previous = regular(path)?.unwrap_or(0);
        let mut offset = if same && previous <= size {
            previous
        } else {
            0
        };
        if offset != size {
            offset -= offset % CHUNK as u64;
        }
        let mut file = OpenOptions::new()
            .read(true)
            .write(true)
            .create(true)
            .truncate(false)
            .open(path)?;
        file.set_len(offset)?;
        if !same {
            fs::write(&sidecar, tag)?;
        }
        file.seek(SeekFrom::Start(offset))?;
        let mut resume = vec![0; IV_BYTES];
        resume.extend_from_slice(offset.to_string().as_bytes());
        self.write(RESUME, &mut resume)?;
        while offset < size {
            let n = (size - offset).min(CHUNK as u64) as usize;
            let frame = self.read(DATA, OFFSET + n)?;
            let plain = &frame[IV_BYTES..];
            if plain.len() != OFFSET + n || plain[..OFFSET] != offset.to_be_bytes() {
                return Err(Error::Validation);
            }
            file.write_all(&plain[OFFSET..])?;
            file.sync_all()?;
            offset += n as u64;
        }
        if digest(self.id, &mut file, size)? != sha256 {
            drop(file);
            // Remove the resume marker first so bad data can never be resumed.
            fs::remove_file(sidecar)
                .and(fs::remove_file(path))
                .map_err(|_| Error::Validation)?;
            return Err(Error::Checksum);
        }
        Ok(())
    }
}

fn local_file(raw: &str) -> Result<&Path> {
    let path = Path::new(raw);
    if !path.is_absolute() || path.file_name().is_none() {
        return Err(Error::Validation);
    }
    Ok(path)
}

pub(super) fn describe(id: i32, path: &str) -> Result<(u64, String)> {
    let path = local_file(path)?;
    require_authenticated(id)?;
    let size = regular(path)?
        .filter(|n| (1..=MAX_SIZE).contains(n))
        .ok_or(Error::Validation)?;
    let sha256 = digest(id, &mut File::open(path)?, size)?;
    Ok((size, sha256))
}

fn hash_text(s: &str) -> bool {
    s.len() == 64
        && s.bytes()
            .all(|c| c.is_ascii_digit() || (b'a'..=b'f').contains(&c))
}

pub(super) struct Package<'a> {
    pub id: i32,
    pub path: &'a str,
    pub size: u64,
    pub sequence: i32,
    pub key: &'a [u8],
    pub client: &'a str,
    pub server: &'a str,
}

impl Package<'_> {
    pub(super) fn transfer(self, expected: Option<(&str, &str)>) -> Result<i32> {
        let Self {
            id,
            path,
            size,
            sequence,
            key,
            client,
            server,
        } = self;
        let path = local_file(path)?;
        require_authenticated(id)?;
        if !(1..=MAX_SIZE).contains(&size)
            || sequence < 0
            || !valid_device_id(client)
            || !valid_device_id(server)
        {
            return Err(Error::Validation);
        }
        let mut channel = Channel {
            id,
            key: FrameKey::new(key).ok_or(Error::Auth)?,
            client,
            server,
            sequence,
            random: SystemRandom::new(),
        };
        if let Some((sha256, tag)) = expected {
            if !hash_text(sha256) || !hash_text(tag) {
                return Err(Error::Validation);
            }
            channel.import(path, size, sha256, tag)?;
        } else {
            channel.export(path, size)?;
        }
        Ok(channel.sequence)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{
        lansync::{self, run},
        put_int, put_text,
        wire::Reader,
    };
    use std::{net::Ipv4Addr, thread};

    fn request(id: i32, path: &Path) -> Vec<u8> {
        let mut data = id.to_be_bytes().to_vec();
        put_text(&mut data, path.to_str().unwrap());
        data
    }

    fn package(id: i32, path: &Path, size: u64) -> Vec<u8> {
        let mut data = request(id, path);
        data.extend_from_slice(&size.to_be_bytes());
        put_int(&mut data, 3);
        put_int(&mut data, 32);
        data.extend_from_slice(&[7; 32]);
        put_text(&mut data, "phone");
        put_text(&mut data, "tablet");
        data
    }

    #[test]
    fn authenticated_transfer_resumes_full_chunks_and_checks_the_whole_package() {
        let (listener, port) = lansync::start(0, true, 1, 5000).unwrap();
        let client = lansync::connect(Ipv4Addr::LOCALHOST, port, true).unwrap();
        let (server, _) = lansync::poll_event(listener).unwrap();
        let dir = std::env::temp_dir().join(format!("raven-lan-{}-{port}", std::process::id()));
        fs::create_dir(&dir).unwrap();
        let source = dir.join("export.part");
        let file = dir.join("staging.part");
        let sidecar = dir.join("staging.part.sha256");
        let content = (0..2 * CHUNK + 37)
            .map(|i| (i % 251) as u8)
            .collect::<Vec<_>>();
        fs::write(&source, &content).unwrap();
        let input = request(server, &source);
        assert_eq!(
            run(810, &input).unwrap(),
            (Error::Auth as i32).to_be_bytes()
        );
        lansync::authenticated(server, 5000).unwrap();
        lansync::authenticated(client, 5000).unwrap();
        let descriptor = run(810, &input).unwrap();
        let mut desc = Reader(&descriptor);
        assert_eq!(desc.int(), Some(0));
        let size = desc.long().unwrap() as u64;
        assert_eq!(size, content.len() as u64);
        let hash = desc.text().unwrap();
        desc.finish().unwrap();

        let mut prefix = content[..CHUNK].to_vec();
        prefix.extend_from_slice(b"partial");
        fs::write(&file, prefix).unwrap();
        let tag = "b".repeat(64);
        fs::write(&sidecar, &tag).unwrap();
        let sender = package(server, &source, size);
        let mut receiver = package(client, &file, size);
        put_text(&mut receiver, hash);
        put_text(&mut receiver, &tag);

        // RESUME and just two DATA frames must advance both sequences from 3 to 6.
        let sent = thread::spawn(move || run(811, &sender).unwrap());
        let result = run(812, &receiver).unwrap();
        assert_eq!(sent.join().unwrap(), result);
        let mut result = Reader(&result);
        assert_eq!(result.int(), Some(0));
        assert_eq!(result.int(), Some(6));
        result.finish().unwrap();
        assert_eq!(fs::read(&file).unwrap(), content);

        // A stale prefix cannot bypass the whole-file digest, even at EOF.
        let mut corrupted = content;
        corrupted[0] ^= 1;
        fs::write(&file, corrupted).unwrap();
        assert_eq!(
            run(812, &receiver).unwrap(),
            (Error::Checksum as i32).to_be_bytes()
        );
        assert!(!sidecar.exists() && !file.exists());
        receive(server, 8192).unwrap();

        // A malformed response cannot trigger any media bytes.
        send(client, RESUME, &[0; OVERHEAD + 1]).unwrap();
        let sent = run(811, &package(server, &source, size)).unwrap();
        assert_eq!(sent, (Error::Auth as i32).to_be_bytes());
        lansync::stop(client).unwrap();
        lansync::stop(listener).unwrap();
        fs::remove_file(source).unwrap();
        fs::remove_dir(dir).unwrap();
    }
}
