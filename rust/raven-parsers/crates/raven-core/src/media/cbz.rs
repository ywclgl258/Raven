//! Streaming Store-mode (`compression = 0`) ZIP32/CBZ writer (op 741).
//! Every source file is read once through one reusable 64 KiB buffer; the local
//! header CRC/sizes are patched in place so no data descriptor is needed.
use super::flag;
use super::image_structure::inspect_file;
use crate::wire::Reader;
use crate::{put_int, put_text};
use std::fs::{self, File};
use std::io::{Read, Seek, SeekFrom, Write};
use std::path::{Path, PathBuf};

const BUFFER_BYTES: usize = 64 * 1024;
const LOCAL_SIGNATURE: u32 = 0x0403_4b50;
const CENTRAL_SIGNATURE: u32 = 0x0201_4b50;
const EOCD_SIGNATURE: u32 = 0x0605_4b50;
const UTF8_FLAG: u16 = 0x0800;
const STORE_METHOD: u16 = 0;
const VERSION: u16 = 20;
const MAX_ENTRIES: i32 = 65535;

struct Entry<'a> {
    name: &'a str,
    source: &'a str,
}

struct CentralEntry {
    name: String,
    crc: u32,
    size: u32,
    offset: u32,
}

/// Removes the partially written temp archive on every path that does not commit.
struct TempFileGuard {
    path: PathBuf,
    committed: bool,
}

impl TempFileGuard {
    fn new(path: PathBuf) -> Self {
        Self {
            path,
            committed: false,
        }
    }

    fn commit(mut self) {
        self.committed = true;
    }
}

impl Drop for TempFileGuard {
    fn drop(&mut self) {
        if !self.committed {
            let _ = fs::remove_file(&self.path);
        }
    }
}

fn failure(message: &str) -> Vec<u8> {
    let mut out = Vec::new();
    put_int(&mut out, 0);
    put_text(&mut out, message);
    out
}

fn success(entry_count: usize, total_bytes: u64) -> Option<Vec<u8>> {
    let mut out = Vec::new();
    put_int(&mut out, 1);
    put_int(&mut out, i32::try_from(entry_count).ok()?);
    out.extend_from_slice(&i64::try_from(total_bytes).ok()?.to_be_bytes());
    Some(out)
}

fn valid_entry_name(name: &str) -> bool {
    !name.is_empty()
        && !name.contains("..")
        && !name.starts_with('/')
        && !name.contains('\\')
        && !name.contains('\0')
}

pub(super) fn run(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let output_path = r.text()?;
    let max_single_bytes = r.long()?;
    let max_total_bytes = r.long()?;
    let validate_image = flag(&mut r)?;
    let entry_count = r.int()?;
    if !(1..=MAX_ENTRIES).contains(&entry_count) {
        return Some(failure("Invalid entry count"));
    }
    let mut entries = Vec::with_capacity(entry_count as usize);
    for _ in 0..entry_count {
        let name = r.text()?;
        let source = r.text()?;
        entries.push(Entry { name, source });
    }
    r.finish()?;
    if output_path.is_empty() {
        return Some(failure("Output path is empty"));
    }
    if max_single_bytes <= 0 || max_total_bytes <= 0 {
        return Some(failure("Invalid size limit"));
    }
    if let Some(entry) = entries.iter().find(|entry| !valid_entry_name(entry.name)) {
        return Some(failure(&format!("Invalid entry name: {}", entry.name)));
    }
    let tmp_path = PathBuf::from(format!("{output_path}.tmp"));
    let guard = TempFileGuard::new(tmp_path.clone());
    let result = write_archive(
        &tmp_path,
        &entries,
        max_single_bytes as u64,
        max_total_bytes as u64,
        validate_image,
    )
    .and_then(|total_bytes| replace_file(&tmp_path, Path::new(output_path)).map(|()| total_bytes));
    match result {
        Ok(total_bytes) => {
            guard.commit();
            success(entries.len(), total_bytes)
        }
        Err(message) => Some(failure(&message)),
    }
}

fn replace_file(tmp: &Path, output: &Path) -> Result<(), String> {
    match fs::rename(tmp, output) {
        Ok(()) => Ok(()),
        Err(error) => {
            #[cfg(windows)]
            {
                if output.exists() {
                    fs::remove_file(output)
                        .map_err(|remove| format!("Cannot replace output: {remove}"))?;
                    return fs::rename(tmp, output)
                        .map_err(|rename| format!("Cannot replace output: {rename}"));
                }
            }
            Err(format!("Cannot replace output: {error}"))
        }
    }
}

fn write_archive(
    tmp_path: &Path,
    entries: &[Entry<'_>],
    max_single: u64,
    max_total: u64,
    validate_image: bool,
) -> Result<u64, String> {
    let mut file =
        File::create(tmp_path).map_err(|error| format!("Cannot create temp file: {error}"))?;
    let mut buffer = vec![0u8; BUFFER_BYTES];
    let mut offset = 0u64;
    let mut total_bytes = 0u64;
    let mut directory = Vec::with_capacity(entries.len());
    for entry in entries {
        let source = Path::new(entry.source);
        let meta =
            fs::metadata(source).map_err(|error| format!("Cannot stat source file: {error}"))?;
        if !meta.is_file() {
            return Err(format!("Source is not a regular file: {}", entry.name));
        }
        let len = meta.len();
        if len == 0 {
            return Err(format!("Source file is empty: {}", entry.name));
        }
        if len > max_single {
            return Err(format!(
                "Source file exceeds single-file limit: {}",
                entry.name
            ));
        }
        if len > u64::from(u32::MAX) {
            return Err(format!("Source file exceeds ZIP32 limit: {}", entry.name));
        }
        total_bytes = total_bytes
            .checked_add(len)
            .ok_or_else(|| "Total size overflow".to_owned())?;
        if total_bytes > max_total || total_bytes > u64::from(u32::MAX) {
            return Err("Total size exceeds limit".to_owned());
        }
        if validate_image {
            let expected =
                i64::try_from(len).map_err(|_| "Source file exceeds size limit".to_owned())?;
            if !inspect_file(source, expected, 0).is_some_and(|code| code & 1 != 0) {
                return Err(format!("Invalid image structure: {}", entry.name));
            }
        }
        let name = entry.name.as_bytes();
        let name_len = u16::try_from(name.len())
            .map_err(|_| format!("Entry name too long: {}", entry.name))?;
        if offset >= u64::from(u32::MAX) {
            return Err("Archive exceeds ZIP32 limit".to_owned());
        }
        let local_header_offset = offset as u32;
        let header_len = 30usize + name.len();
        let after_header = offset
            .checked_add(header_len as u64)
            .ok_or_else(|| "Archive exceeds ZIP32 limit".to_owned())?;
        if after_header >= u64::from(u32::MAX) {
            return Err("Archive exceeds ZIP32 limit".to_owned());
        }
        let mut header = Vec::with_capacity(header_len);
        header.extend_from_slice(&LOCAL_SIGNATURE.to_le_bytes());
        header.extend_from_slice(&VERSION.to_le_bytes());
        header.extend_from_slice(&UTF8_FLAG.to_le_bytes());
        header.extend_from_slice(&STORE_METHOD.to_le_bytes());
        header.extend_from_slice(&0u16.to_le_bytes());
        header.extend_from_slice(&0u16.to_le_bytes());
        header.extend_from_slice(&0u32.to_le_bytes());
        header.extend_from_slice(&0u32.to_le_bytes());
        header.extend_from_slice(&0u32.to_le_bytes());
        header.extend_from_slice(&name_len.to_le_bytes());
        header.extend_from_slice(&0u16.to_le_bytes());
        header.extend_from_slice(name);
        file.write_all(&header)
            .map_err(|error| format!("Cannot write archive: {error}"))?;
        offset = after_header;

        let mut input =
            File::open(source).map_err(|error| format!("Cannot open source file: {error}"))?;
        let mut hasher = crc32fast::Hasher::new();
        let mut remaining = len;
        while remaining > 0 {
            let to_read = remaining.min(buffer.len() as u64) as usize;
            let read = loop {
                match input.read(&mut buffer[..to_read]) {
                    Ok(0) => return Err(format!("Source file ended early: {}", entry.name)),
                    Ok(read) => break read,
                    Err(error) if error.kind() == std::io::ErrorKind::Interrupted => continue,
                    Err(error) => return Err(format!("Cannot read source file: {error}")),
                }
            };
            file.write_all(&buffer[..read])
                .map_err(|error| format!("Cannot write archive: {error}"))?;
            hasher.update(&buffer[..read]);
            remaining -= read as u64;
            offset += read as u64;
        }
        let mut probe = [0u8; 1];
        if input
            .read(&mut probe)
            .map_err(|error| format!("Cannot read source file: {error}"))?
            != 0
        {
            return Err(format!(
                "Source file changed during packing: {}",
                entry.name
            ));
        }
        if offset >= u64::from(u32::MAX) {
            return Err("Archive exceeds ZIP32 limit".to_owned());
        }
        let crc = hasher.finalize();
        let size = len as u32;
        file.seek(SeekFrom::Start(u64::from(local_header_offset) + 14))
            .map_err(|error| format!("Cannot seek archive: {error}"))?;
        let mut patch = [0u8; 12];
        patch[..4].copy_from_slice(&crc.to_le_bytes());
        patch[4..8].copy_from_slice(&size.to_le_bytes());
        patch[8..12].copy_from_slice(&size.to_le_bytes());
        file.write_all(&patch)
            .map_err(|error| format!("Cannot write archive: {error}"))?;
        file.seek(SeekFrom::Start(offset))
            .map_err(|error| format!("Cannot seek archive: {error}"))?;
        directory.push(CentralEntry {
            name: entry.name.to_owned(),
            crc,
            size,
            offset: local_header_offset,
        });
    }

    let central_offset = offset;
    if central_offset >= u64::from(u32::MAX) {
        return Err("Archive exceeds ZIP32 limit".to_owned());
    }
    let mut central = Vec::new();
    for item in &directory {
        let name = item.name.as_bytes();
        let name_len =
            u16::try_from(name.len()).map_err(|_| format!("Entry name too long: {}", item.name))?;
        central.extend_from_slice(&CENTRAL_SIGNATURE.to_le_bytes());
        central.extend_from_slice(&VERSION.to_le_bytes());
        central.extend_from_slice(&VERSION.to_le_bytes());
        central.extend_from_slice(&UTF8_FLAG.to_le_bytes());
        central.extend_from_slice(&STORE_METHOD.to_le_bytes());
        central.extend_from_slice(&0u16.to_le_bytes());
        central.extend_from_slice(&0u16.to_le_bytes());
        central.extend_from_slice(&item.crc.to_le_bytes());
        central.extend_from_slice(&item.size.to_le_bytes());
        central.extend_from_slice(&item.size.to_le_bytes());
        central.extend_from_slice(&name_len.to_le_bytes());
        central.extend_from_slice(&0u16.to_le_bytes());
        central.extend_from_slice(&0u16.to_le_bytes());
        central.extend_from_slice(&0u16.to_le_bytes());
        central.extend_from_slice(&0u16.to_le_bytes());
        central.extend_from_slice(&0u32.to_le_bytes());
        central.extend_from_slice(&item.offset.to_le_bytes());
        central.extend_from_slice(name);
    }
    let central_size =
        u32::try_from(central.len()).map_err(|_| "Archive exceeds ZIP32 limit".to_owned())?;
    let central_end = central_offset
        .checked_add(u64::from(central_size))
        .ok_or_else(|| "Archive exceeds ZIP32 limit".to_owned())?;
    if central_end >= u64::from(u32::MAX) {
        return Err("Archive exceeds ZIP32 limit".to_owned());
    }
    file.write_all(&central)
        .map_err(|error| format!("Cannot write archive: {error}"))?;

    let count = u16::try_from(entries.len()).map_err(|_| "Invalid entry count".to_owned())?;
    let mut eocd = Vec::with_capacity(22);
    eocd.extend_from_slice(&EOCD_SIGNATURE.to_le_bytes());
    eocd.extend_from_slice(&0u16.to_le_bytes());
    eocd.extend_from_slice(&0u16.to_le_bytes());
    eocd.extend_from_slice(&count.to_le_bytes());
    eocd.extend_from_slice(&count.to_le_bytes());
    eocd.extend_from_slice(&central_size.to_le_bytes());
    eocd.extend_from_slice(&(central_offset as u32).to_le_bytes());
    eocd.extend_from_slice(&0u16.to_le_bytes());
    file.write_all(&eocd)
        .map_err(|error| format!("Cannot write archive: {error}"))?;
    file.flush()
        .map_err(|error| format!("Cannot flush archive: {error}"))?;
    Ok(total_bytes)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::wire::Reader;
    use crate::{put_int, put_text};
    use std::path::{Path, PathBuf};

    fn temp_root(name: &str) -> PathBuf {
        let root = std::env::temp_dir().join(format!("raven-cbz-{}-{name}", std::process::id()));
        let _ = fs::remove_dir_all(&root);
        fs::create_dir_all(&root).unwrap();
        root
    }

    fn valid_png(payload: &[u8]) -> Vec<u8> {
        let mut out = vec![0x89, b'P', b'N', b'G', 0x0d, 0x0a, 0x1a, 0x0a];
        out.extend_from_slice(&13u32.to_be_bytes());
        out.extend_from_slice(b"IHDR");
        out.extend_from_slice(&[0, 0, 0, 1, 0, 0, 0, 1, 8, 2, 0, 0, 0]);
        out.extend_from_slice(&[0, 0, 0, 0]);
        out.extend_from_slice(&(payload.len() as u32).to_be_bytes());
        out.extend_from_slice(b"IDAT");
        out.extend_from_slice(payload);
        out.extend_from_slice(&[0, 0, 0, 0]);
        out.extend_from_slice(&0u32.to_be_bytes());
        out.extend_from_slice(b"IEND");
        out.extend_from_slice(&0xae42_6082u32.to_be_bytes());
        out
    }

    fn frame(
        output: &Path,
        max_single: i64,
        max_total: i64,
        validate: bool,
        entries: &[(&str, &PathBuf)],
    ) -> Vec<u8> {
        let mut out = Vec::new();
        put_text(&mut out, output.to_str().unwrap());
        out.extend_from_slice(&max_single.to_be_bytes());
        out.extend_from_slice(&max_total.to_be_bytes());
        put_int(&mut out, i32::from(validate));
        put_int(&mut out, entries.len() as i32);
        for (name, source) in entries {
            put_text(&mut out, name);
            put_text(&mut out, source.to_str().unwrap());
        }
        out
    }

    struct PackResult {
        ok: i32,
        entry_count: i32,
        total_bytes: i64,
        message: String,
    }

    fn decode(frame: &[u8]) -> PackResult {
        let mut r = Reader(frame);
        let ok = r.int().unwrap();
        let (entry_count, total_bytes, message) = if ok == 1 {
            (r.int().unwrap(), r.long().unwrap(), String::new())
        } else {
            (0, 0, r.text().unwrap().to_owned())
        };
        r.finish().unwrap();
        PackResult {
            ok,
            entry_count,
            total_bytes,
            message,
        }
    }

    fn u16_at(bytes: &[u8], offset: usize) -> u16 {
        u16::from_le_bytes(bytes[offset..offset + 2].try_into().unwrap())
    }

    fn u32_at(bytes: &[u8], offset: usize) -> u32 {
        u32::from_le_bytes(bytes[offset..offset + 4].try_into().unwrap())
    }

    fn parse_archive(bytes: &[u8]) -> Vec<(String, u32, Vec<u8>)> {
        assert_eq!(&bytes[..4], b"PK\x03\x04");
        let eocd = bytes.len() - 22;
        assert_eq!(&bytes[eocd..eocd + 4], b"PK\x05\x06");
        let count = u16_at(bytes, eocd + 10) as usize;
        let central_size = u32_at(bytes, eocd + 12) as usize;
        let central_offset = u32_at(bytes, eocd + 16) as usize;
        assert_eq!(central_offset + central_size, eocd);
        let mut entries = Vec::new();
        let mut pos = central_offset;
        for _ in 0..count {
            assert_eq!(&bytes[pos..pos + 4], b"PK\x01\x02");
            assert_eq!(u16_at(bytes, pos + 8), UTF8_FLAG);
            assert_eq!(u16_at(bytes, pos + 10), STORE_METHOD);
            assert_eq!(u16_at(bytes, pos + 12), 0);
            assert_eq!(u16_at(bytes, pos + 14), 0);
            let crc = u32_at(bytes, pos + 16);
            let compressed = u32_at(bytes, pos + 20);
            let uncompressed = u32_at(bytes, pos + 24);
            let name_len = u16_at(bytes, pos + 28) as usize;
            let extra_len = u16_at(bytes, pos + 30) as usize;
            let comment_len = u16_at(bytes, pos + 32) as usize;
            let local_offset = u32_at(bytes, pos + 42) as usize;
            let name = String::from_utf8(bytes[pos + 46..pos + 46 + name_len].to_vec()).unwrap();
            pos += 46 + name_len + extra_len + comment_len;

            let local = local_offset;
            assert_eq!(&bytes[local..local + 4], b"PK\x03\x04");
            assert_eq!(u16_at(bytes, local + 6), UTF8_FLAG);
            assert_eq!(u16_at(bytes, local + 8), STORE_METHOD);
            assert_eq!(u16_at(bytes, local + 10), 0);
            assert_eq!(u16_at(bytes, local + 12), 0);
            assert_eq!(u32_at(bytes, local + 14), crc);
            assert_eq!(u32_at(bytes, local + 18), compressed);
            assert_eq!(u32_at(bytes, local + 22), uncompressed);
            let local_name_len = u16_at(bytes, local + 26) as usize;
            let local_extra_len = u16_at(bytes, local + 28) as usize;
            assert_eq!(
                &bytes[local + 30..local + 30 + local_name_len],
                name.as_bytes()
            );
            let payload_start = local + 30 + local_name_len + local_extra_len;
            let payload = bytes[payload_start..payload_start + uncompressed as usize].to_vec();
            assert_eq!(crc, crc32fast::hash(&payload));
            entries.push((name, crc, payload));
        }
        assert_eq!(pos, central_offset + central_size);
        entries
    }

    #[test]
    fn packs_store_mode_zip_with_matching_crc_and_payloads() {
        let root = temp_root("valid");
        let page1 = valid_png(b"page-one");
        let page2 = valid_png(b"page-two-longer");
        let source1 = root.join("one.png");
        let source2 = root.join("two.png");
        fs::write(&source1, &page1).unwrap();
        fs::write(&source2, &page2).unwrap();
        let output = root.join("book.cbz");
        let data = frame(
            &output,
            i64::MAX,
            i64::MAX,
            true,
            &[("000001.png", &source1), ("000002.png", &source2)],
        );
        let result = decode(&crate::media::run(741, &data).unwrap());
        assert_eq!(result.ok, 1);
        assert_eq!(result.entry_count, 2);
        assert_eq!(result.total_bytes, (page1.len() + page2.len()) as i64);
        let archive = fs::read(&output).unwrap();
        assert!(archive.starts_with(b"PK\x03\x04"));
        let entries = parse_archive(&archive);
        assert_eq!(entries.len(), 2);
        assert_eq!(entries[0].0, "000001.png");
        assert_eq!(entries[0].2, page1);
        assert_eq!(entries[1].0, "000002.png");
        assert_eq!(entries[1].2, page2);
        assert!(!root.join("book.cbz.tmp").exists());
        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn crc32_matches_known_vector() {
        let root = temp_root("crc");
        let source = root.join("vector.bin");
        fs::write(&source, b"123456789").unwrap();
        let output = root.join("vector.cbz");
        let data = frame(
            &output,
            i64::MAX,
            i64::MAX,
            false,
            &[("000001.bin", &source)],
        );
        let result = decode(&crate::media::run(741, &data).unwrap());
        assert_eq!(result.ok, 1);
        let entries = parse_archive(&fs::read(&output).unwrap());
        assert_eq!(entries[0].1, 0xcbf4_3926);
        assert_eq!(entries[0].2, b"123456789");
        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn rejects_path_traversal_entry_names() {
        let root = temp_root("traversal");
        let source = root.join("page.png");
        fs::write(&source, valid_png(b"page")).unwrap();
        for name in ["../x", "/abs", "a\\b", "..", ""] {
            let output = root.join("book.cbz");
            let data = frame(&output, i64::MAX, i64::MAX, false, &[(name, &source)]);
            let result = decode(&crate::media::run(741, &data).unwrap());
            assert_eq!(result.ok, 0, "name={name}");
            assert!(!result.message.is_empty());
            assert!(!output.exists());
            assert!(!root.join("book.cbz.tmp").exists());
        }
        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn rejects_single_file_limit_and_cleans_temp() {
        let root = temp_root("single-limit");
        let source = root.join("page.png");
        fs::write(&source, valid_png(b"page-limit")).unwrap();
        let output = root.join("book.cbz");
        let data = frame(&output, 8, i64::MAX, false, &[("000001.png", &source)]);
        let result = decode(&crate::media::run(741, &data).unwrap());
        assert_eq!(result.ok, 0);
        assert!(result.message.contains("single-file limit"));
        assert!(!output.exists());
        assert!(!root.join("book.cbz.tmp").exists());
        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn rejects_total_limit_and_cleans_temp() {
        let root = temp_root("total-limit");
        let source1 = root.join("one.png");
        let source2 = root.join("two.png");
        let page = valid_png(b"page");
        fs::write(&source1, &page).unwrap();
        fs::write(&source2, &page).unwrap();
        let output = root.join("book.cbz");
        let data = frame(
            &output,
            i64::MAX,
            page.len() as i64 + 1,
            false,
            &[("000001.png", &source1), ("000002.png", &source2)],
        );
        let result = decode(&crate::media::run(741, &data).unwrap());
        assert_eq!(result.ok, 0);
        assert!(result.message.contains("Total size exceeds limit"));
        assert!(!output.exists());
        assert!(!root.join("book.cbz.tmp").exists());
        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn rejects_corrupt_image_when_validation_is_enabled_and_cleans_temp() {
        let root = temp_root("corrupt");
        let source = root.join("bad.png");
        fs::write(&source, b"not-a-real-image").unwrap();
        let output = root.join("book.cbz");
        let data = frame(
            &output,
            i64::MAX,
            i64::MAX,
            true,
            &[("000001.png", &source)],
        );
        let result = decode(&crate::media::run(741, &data).unwrap());
        assert_eq!(result.ok, 0);
        assert!(result.message.contains("Invalid image structure"));
        assert!(!output.exists());
        assert!(!root.join("book.cbz.tmp").exists());
        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn rejects_invalid_entry_count() {
        let mut data = Vec::new();
        put_text(&mut data, "unused.cbz");
        data.extend_from_slice(&100i64.to_be_bytes());
        data.extend_from_slice(&100i64.to_be_bytes());
        put_int(&mut data, 0);
        put_int(&mut data, 0);
        let result = decode(&crate::media::run(741, &data).unwrap());
        assert_eq!(result.ok, 0);
        assert!(result.message.contains("entry count"));
    }
}
