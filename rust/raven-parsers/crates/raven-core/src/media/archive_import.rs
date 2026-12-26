//! ZIP32 reader. Only the central directory is indexed. Entry names are identifiers,
//! never output paths. Op 747 rechecks each selected entry against the private copy.
use crate::{put_int, put_text, wire::Reader};
use flate2::{Decompress, FlushDecompress, Status};
use std::{
    collections::HashMap,
    fs::File,
    io::{BufRead, BufReader, Read, Seek, SeekFrom, Write},
};

pub(crate) type Result<T> = std::result::Result<T, &'static str>;
const INVALID: &str = "ZIP 压缩包损坏或格式不受支持";
const QUOTA: &str = "压缩包解压大小超过上限";
const WRITE: &str = "无法写入导入临时文件";
const MAX_NAME: usize = 4096;
const MAX_ENTRIES: usize = 10000;
const MAX_PAGE: u64 = 50 << 20;
const MAX_BOOK: u64 = 1 << 30;
const EPUB_ENTRY: u64 = 20 << 20;
pub(crate) const EPUB_TOTAL: u64 = 256 << 20;

fn short(bytes: &[u8], at: usize) -> usize {
    u16::from_le_bytes([bytes[at], bytes[at + 1]]) as usize
}
fn long(bytes: &[u8], at: usize) -> u64 {
    (short(bytes, at) as u64) | ((short(bytes, at + 2) as u64) << 16)
}

pub(crate) fn safe_name(name: &str) -> bool {
    name.len() <= MAX_NAME
        && !name.contains(['\0', ':'])
        && !name.split('/').any(|s| matches!(s, "" | "." | ".."))
}

pub(crate) struct Entry {
    name: String,
    central: u64,
    local: u64,
    method: usize,
    flags: usize,
    crc: u64,
    packed: u64,
    pub(crate) size: u64,
}

impl Entry {
    fn read(file: &mut impl Read, central: u64) -> Result<(Self, usize)> {
        let mut h = [0; 46];
        file.read_exact(&mut h).map_err(|_| INVALID)?;
        let flags = short(&h, 8);
        let method = short(&h, 10);
        let len = short(&h, 28);
        let local = long(&h, 42);
        let packed = long(&h, 20);
        let size = long(&h, 24);
        if &h[..4] != b"PK\x01\x02"
            || short(&h, 34) != 0
            || flags & !0x080e != 0
            || !matches!(method, 0 | 8)
            || (method == 0 && packed != size)
            || len == 0
            || len > MAX_NAME
            || local + 30 + len as u64 + packed > central
        {
            return Err(INVALID);
        }
        let mut name = vec![0; len];
        file.read_exact(&mut name).map_err(|_| INVALID)?;
        let name = String::from_utf8(name)
            .map_err(|_| INVALID)?
            .replace('\\', "/");
        let skip = short(&h, 30) + short(&h, 32);
        Ok((
            Self {
                name,
                central,
                local,
                method,
                flags,
                crc: long(&h, 16),
                packed,
                size,
            },
            skip,
        ))
    }

    pub(crate) fn encode(&self, out: &mut Vec<u8>) -> Result<()> {
        if out.len() + 20 + self.name.len() > crate::MAX_BYTES {
            return Err(QUOTA);
        }
        put_text(out, &self.name);
        out.extend(self.central.to_be_bytes());
        out.extend(self.size.to_be_bytes());
        Ok(())
    }

    fn copy_to(&self, file: &mut File, target: &mut impl Write) -> Result<()> {
        file.seek(SeekFrom::Start(self.local))
            .map_err(|_| INVALID)?;
        let mut h = [0; 30];
        file.read_exact(&mut h).map_err(|_| INVALID)?;
        if &h[..4] != b"PK\x03\x04"
            || short(&h, 6) != self.flags
            || short(&h, 8) != self.method
            || short(&h, 26) != self.name.len()
            || self.flags & 8 == 0
                && (long(&h, 14) != self.crc
                    || long(&h, 18) != self.packed
                    || long(&h, 22) != self.size)
        {
            return Err(INVALID);
        }
        let mut name = vec![0; self.name.len()];
        file.read_exact(&mut name).map_err(|_| INVALID)?;
        let start = file
            .seek(SeekFrom::Current(short(&h, 28) as i64))
            .map_err(|_| INVALID)?;
        if start + self.packed > self.central
            || String::from_utf8(name)
                .map_err(|_| INVALID)?
                .replace('\\', "/")
                != self.name
        {
            return Err(INVALID);
        }
        let mut crc = crc32fast::Hasher::new();
        let mut remaining = self.size;
        let mut sink = |chunk: &[u8]| {
            remaining = remaining.checked_sub(chunk.len() as u64).ok_or(QUOTA)?;
            crc.update(chunk);
            target.write_all(chunk).map_err(|_| WRITE)
        };
        let mut input = BufReader::with_capacity(64 << 10, file.take(self.packed));
        if self.method == 0 {
            while !input.fill_buf().map_err(|_| INVALID)?.is_empty() {
                let len = input.buffer().len();
                sink(input.buffer())?;
                input.consume(len);
            }
        } else {
            // Require an actual DEFLATE end marker, even when all advertised bytes arrived.
            let mut decoder = Decompress::new(false);
            let mut buf = vec![0; 64 << 10];
            loop {
                let before = (decoder.total_in(), decoder.total_out());
                let status = decoder
                    .decompress(
                        input.fill_buf().map_err(|_| INVALID)?,
                        &mut buf,
                        FlushDecompress::None,
                    )
                    .map_err(|_| INVALID)?;
                let used = (decoder.total_in() - before.0) as usize;
                let count = (decoder.total_out() - before.1) as usize;
                input.consume(used);
                sink(&buf[..count])?;
                if status == Status::StreamEnd && decoder.total_in() == self.packed {
                    break;
                }
                if status == Status::StreamEnd || used + count == 0 {
                    return Err(INVALID);
                }
            }
        }
        if remaining != 0 || u64::from(crc.finalize()) != self.crc {
            return Err(INVALID);
        }
        Ok(())
    }

    fn bytes(&self, file: &mut File) -> Result<Vec<u8>> {
        let mut bytes = Vec::new();
        self.copy_to(file, &mut bytes)?;
        Ok(bytes)
    }
}

pub(crate) struct Archive {
    file: File,
    entries: Vec<Entry>,
    by_name: HashMap<String, usize>,
}

impl Archive {
    pub(crate) fn get(&self, name: &str) -> Option<&Entry> {
        self.by_name.get(name).map(|&i| &self.entries[i])
    }

    pub(crate) fn read(&mut self, name: &str, missing: &'static str) -> Result<Vec<u8>> {
        let index = *self.by_name.get(name).ok_or(missing)?;
        self.entries[index].bytes(&mut self.file)
    }

    fn open(path: &str, count: usize, single: u64, total: u64) -> Result<Self> {
        let mut file = File::open(path).map_err(|_| INVALID)?;
        let size = file.metadata().map_err(|_| INVALID)?.len();
        if !(22..=MAX_BOOK + (32 << 20)).contains(&size) {
            return Err(INVALID);
        }
        let mut tail = vec![0; size.min(65535 + 22) as usize];
        file.seek(SeekFrom::End(-(tail.len() as i64)))
            .map_err(|_| INVALID)?;
        file.read_exact(&mut tail).map_err(|_| INVALID)?;
        let end = (0..=tail.len() - 22)
            .rev()
            .find(|&i| {
                &tail[i..i + 4] == b"PK\x05\x06" && i + 22 + short(&tail, i + 20) == tail.len()
            })
            .ok_or(INVALID)?;
        let h = &tail[end..];
        let n = short(h, 10);
        let start = long(h, 16);
        let length = long(h, 12);
        if long(h, 4) != 0 || short(h, 8) != n || start + length + h.len() as u64 != size {
            return Err(INVALID);
        }
        if n > count.min(MAX_ENTRIES) {
            return Err("压缩包条目过多");
        }
        if length > crate::MAX_BYTES as u64 {
            return Err(QUOTA);
        }
        file.seek(SeekFrom::Start(start)).map_err(|_| INVALID)?;
        let mut directory = BufReader::new((&mut file).take(length));
        let mut position = start;
        let mut entries = Vec::with_capacity(n);
        let mut by_name = HashMap::new();
        let mut budget = total.min(MAX_BOOK);
        for _ in 0..n {
            let (entry, skip) = Entry::read(&mut directory, position)?;
            if entry.local + 30 + entry.name.len() as u64 + entry.packed > start {
                return Err(INVALID);
            }
            position += (46 + entry.name.len() + skip) as u64;
            if skip != 0 {
                let mut extra = (&mut directory).take(skip as u64);
                std::io::copy(&mut extra, &mut std::io::sink()).map_err(|_| INVALID)?;
            }
            if entry.size > single.min(MAX_PAGE) {
                return Err(QUOTA);
            }
            budget = budget.checked_sub(entry.size).ok_or(QUOTA)?;
            if !safe_name(&entry.name) {
                continue;
            }
            if by_name.insert(entry.name.clone(), entries.len()).is_some() {
                return Err(INVALID);
            }
            entries.push(entry);
        }
        if position != start + length {
            return Err(INVALID);
        }
        Ok(Self {
            file,
            entries,
            by_name,
        })
    }
}

// Staged targets are chosen by the caller. Exclusive creation prevents following
// an existing link or overwriting a page when import is retried.
fn extract(
    path: &str,
    name: &str,
    position: u64,
    expected: u64,
    output: &str,
    chapter: bool,
) -> Result<Vec<u8>> {
    let mut file = File::open(path).map_err(|_| INVALID)?;
    file.seek(SeekFrom::Start(position)).map_err(|_| INVALID)?;
    let (entry, _) = Entry::read(&mut file, position)?;
    if entry.name != name
        || !safe_name(name)
        || entry.size != expected
        || entry.size > if chapter { EPUB_ENTRY } else { MAX_PAGE }
    {
        return Err(INVALID);
    }
    let mut result = vec![0, 0, 0, 1];
    if chapter {
        let bytes = entry.bytes(&mut file)?;
        if let Some(frame) = crate::books::epub::paragraphs(&bytes) {
            put_int(&mut result, 1);
            result.extend(frame);
            return Ok(result);
        }
        // Legacy GB18030 stays on the host decoder.
        write_new(output, |f| f.write_all(&bytes).map_err(|_| WRITE))?;
    } else {
        write_new(output, |f| entry.copy_to(&mut file, f))?;
    }
    put_int(&mut result, 0);
    Ok(result)
}

fn write_new(path: &str, write: impl FnOnce(&mut File) -> Result<()>) -> Result<()> {
    let mut file = File::create_new(path).map_err(|_| WRITE)?;
    let result = write(&mut file).and_then(|_| file.flush().map_err(|_| WRITE));
    if result.is_err() {
        drop(file);
        std::fs::remove_file(path).map_err(|_| WRITE)?;
    }
    result
}

pub(super) fn run(kind: i32, mut r: Reader<'_>) -> Option<Vec<u8>> {
    let path = r.text()?;
    let result = match kind {
        745 => {
            r.finish()?;
            Archive::open(path, MAX_ENTRIES, EPUB_ENTRY, EPUB_TOTAL)
                .and_then(crate::books::epub::index)
        }
        746 => {
            let count = usize::try_from(r.int()?).ok()?;
            let single = u64::try_from(r.long()?).ok()?;
            let total = u64::try_from(r.long()?).ok()?;
            r.finish()?;
            Archive::open(path, count, single, total).and_then(|archive| {
                let mut out = vec![0, 0, 0, 1];
                put_int(&mut out, archive.entries.len() as i32);
                for entry in archive.entries {
                    entry.encode(&mut out)?;
                }
                Ok(out)
            })
        }
        747 => {
            let name = r.text()?;
            let position = u64::try_from(r.long()?).ok()?;
            let expected = u64::try_from(r.long()?).ok()?;
            let output = r.text()?;
            let chapter = super::flag(&mut r)?;
            r.finish()?;
            extract(path, name, position, expected, output, chapter)
        }
        _ => return None,
    };
    Some(result.unwrap_or_else(|error| {
        let mut frame = vec![0; 4];
        put_text(&mut frame, error);
        frame
    }))
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::fs;

    #[test]
    fn stored_cbz_round_trip_checks_limits_and_never_overwrites() {
        let dir = std::env::temp_dir().join(format!("raven-cbz-import-{}", std::process::id()));
        fs::create_dir(&dir).unwrap();
        let source = dir.join("page");
        let archive = dir.join("input.cbz");
        let output = dir.join("0.image");
        let path = archive.to_str().unwrap();
        let data = vec![12; 145_000];
        fs::write(&source, &data).unwrap();
        let name = "chapter/1.png";
        let mut frame = Vec::new();
        put_text(&mut frame, path);
        frame.extend(MAX_PAGE.to_be_bytes());
        frame.extend(MAX_BOOK.to_be_bytes());
        put_int(&mut frame, 0);
        put_int(&mut frame, 1);
        put_text(&mut frame, name);
        put_text(&mut frame, source.to_str().unwrap());
        let packed = crate::media::run(741, &frame).unwrap();
        assert_eq!(Reader(&packed).int(), Some(1));
        assert!(Archive::open(path, 0, MAX_PAGE, MAX_BOOK).is_err());
        assert!(Archive::open(path, 1, 4096, MAX_BOOK).is_err());
        assert!(Archive::open(path, 1, MAX_PAGE, 4096).is_err());
        let index = Archive::open(path, 1, MAX_PAGE, MAX_BOOK).unwrap();
        let entry = index.get(name).unwrap();
        let read = |target: &std::path::Path| {
            extract(
                path,
                name,
                entry.central,
                entry.size,
                target.to_str().unwrap(),
                false,
            )
        };
        read(&output).unwrap();
        assert_eq!(fs::read(&output).unwrap(), data);
        assert_eq!(read(&output), Err(WRITE));
        drop(index);
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn unsafe_names_never_become_index_keys() {
        for name in [
            "",
            "/page",
            "C:/page",
            "../page",
            "a/../page",
            "folder/",
            "//server/file",
            "a\0b",
        ] {
            assert!(!safe_name(name));
        }
        assert!(safe_name("章节/第 1 页.png"));
    }
}
