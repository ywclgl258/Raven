//! Local book manifests (748) and downloaded page audits (749). Files are
//! addressed only by single components relative to the caller's storage root.
use super::{flag, image_structure};
use crate::{put_int, put_text, wire::Reader, MAX_BYTES};
use ring::digest::{digest, SHA256};
use serde::Deserialize;
use std::{
    collections::HashMap,
    fmt::Write,
    fs::{self, File, Metadata},
    io::Read,
    path::Path,
    time::UNIX_EPOCH,
};

const MAX_MANIFEST: u64 = 2 << 20;
const MAX_PAGE_JSON: u64 = 128 << 10;
const MAX_IMAGE: i64 = 24 << 20;

fn blank(s: &str) -> bool {
    s.chars()
        .all(|c| (c.is_whitespace() && c != '\u{85}') || ('\u{1c}'..='\u{1f}').contains(&c))
}

fn plain(meta: &Metadata) -> bool {
    #[cfg(windows)]
    {
        use std::os::windows::fs::MetadataExt;
        if meta.file_attributes() & 0x400 != 0 {
            return false;
        }
    }
    !meta.is_symlink()
}

fn regular(path: &Path) -> Option<Metadata> {
    fs::symlink_metadata(path)
        .ok()
        .filter(|m| plain(m) && m.is_file())
}

fn bounded_json<T: serde::de::DeserializeOwned>(path: &Path, length: u64) -> Option<T> {
    let mut bytes = Vec::with_capacity(length as usize);
    File::open(path)
        .ok()?
        .take(length + 1)
        .read_to_end(&mut bytes)
        .ok()?;
    if bytes.len() as u64 != length {
        return None;
    }
    serde_json::from_slice(&bytes).ok()
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Book {
    id: String,
    title: String,
    files: Vec<String>,
    bytes: i64,
    imported_at: i64,
    #[serde(default = "comic")]
    kind: String,
    #[serde(default)]
    thumb_file_name: String,
}

fn comic() -> String {
    "COMIC".into()
}

fn numbered(name: &str, prefix: &str, suffix: &str) -> bool {
    name.strip_prefix(prefix)
        .and_then(|s| s.strip_suffix(suffix))
        .is_some_and(|s| !s.is_empty() && s.bytes().all(|b| b.is_ascii_digit()))
}

impl Book {
    fn valid(&self, dir: &Path, id: &str) -> bool {
        if self.id != id || blank(&self.title) || !(1..=2000).contains(&self.files.len()) {
            return false;
        }
        let thumb = self.thumb_file_name.as_str();
        if !blank(thumb) {
            let valid = match self.kind.as_str() {
                "VIDEO" => matches!(thumb, "thumb.png" | "thumb.jpg"),
                "NOVEL" => thumb.strip_prefix("cover.").is_some_and(|ext| {
                    (2..=5).contains(&ext.len()) && ext.bytes().all(|b| b.is_ascii_alphanumeric())
                }),
                _ => false,
            };
            // Thumbnails are optional even when named by a manifest.
            if !valid || fs::symlink_metadata(dir.join(thumb)).is_ok_and(|m| !plain(&m)) {
                return false;
            }
        }
        self.files.iter().all(|name| {
            let valid = match self.kind.as_str() {
                "NOVEL" => numbered(name, "chapter_", ".json"),
                "VIDEO" => {
                    self.files.len() == 1
                        && !name.contains(['/', '\\', ':'])
                        && name.rsplit_once('.').is_some_and(|(_, ext)| {
                            matches!(
                                ext.to_ascii_lowercase().as_str(),
                                "mp4" | "webm" | "mkv" | "m4v" | "mov" | "3gp" | "ts"
                            )
                        })
                }
                "COMIC" | "SERIAL_COMIC" | "PHOTO" | "AUDIO" => numbered(name, "", ".image"),
                _ => false,
            };
            valid && regular(&dir.join(name)).is_some()
        })
    }
}

/// A zero length in a result row refers to the caller's immutable cache
/// snapshot. Never serialize the Room metadata overlay back into the cache.
pub(super) fn scan(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let root = Path::new(r.text()?);
    if !root.is_absolute() {
        return None;
    }
    let mut known = HashMap::new();
    for _ in 0..r.count()? {
        known.insert(r.text()?, (r.long()?, r.long()?));
    }
    r.finish()?;
    let mut out = vec![0; 4];
    let mut count = 0_i32;
    let Ok(entries) = fs::read_dir(root) else {
        return Some((-2_i32).to_be_bytes().to_vec());
    };
    for entry in entries {
        let Ok(entry) = entry else {
            return Some((-2_i32).to_be_bytes().to_vec());
        };
        let Ok(id) = entry.file_name().into_string() else {
            continue;
        };
        if id.len() != 64
            || !id
                .bytes()
                .all(|b| b.is_ascii_digit() || (b'a'..=b'f').contains(&b))
        {
            continue;
        }
        let dir = entry.path();
        if !entry.metadata().is_ok_and(|m| plain(&m) && m.is_dir()) {
            continue;
        }
        let path = dir.join("book.json");
        let Some(meta) = regular(&path).filter(|m| (1..=MAX_MANIFEST).contains(&m.len())) else {
            continue;
        };
        let length = meta.len() as i64;
        let modified = meta
            .modified()
            .ok()
            .and_then(|stamp| stamp.duration_since(UNIX_EPOCH).ok())
            .and_then(|delta| i64::try_from(delta.as_millis()).ok())
            .unwrap_or_default();
        if known.get(id.as_str()) == Some(&(length, modified)) {
            put_text(&mut out, &id);
            out.extend(0_i64.to_be_bytes());
        } else {
            let Some(book) = bounded_json::<Book>(&path, meta.len()).filter(|b| b.valid(&dir, &id))
            else {
                continue;
            };
            put_text(&mut out, &id);
            out.extend(length.to_be_bytes());
            out.extend(modified.to_be_bytes());
            put_text(&mut out, &book.title);
            out.extend(book.bytes.to_be_bytes());
            out.extend(book.imported_at.to_be_bytes());
            put_text(&mut out, &book.kind);
            put_text(&mut out, &book.thumb_file_name);
            put_int(&mut out, book.files.len() as i32);
            // Reader order is explicitly authored in book.json.
            for name in book.files {
                put_text(&mut out, &name);
            }
        }
        if out.len() > MAX_BYTES {
            // Explicit instruction to page through single manifests instead of a truncated list.
            return Some((-1_i32).to_be_bytes().to_vec());
        }
        count += 1;
    }
    out[..4].copy_from_slice(&count.to_be_bytes());
    Some(out)
}

fn page_key(value: &str) -> String {
    let mut key = String::with_capacity(64);
    for b in digest(&SHA256, value.as_bytes()).as_ref() {
        write!(key, "{b:02x}").unwrap();
    }
    key
}

fn page_metadata(folder: &Path, key: &str, index: usize, url: &str) -> Option<i64> {
    let file = folder.join(format!("{key}.page.json"));
    let len = regular(&file)?.len();
    if !(1..=MAX_PAGE_JSON).contains(&len) {
        return None;
    }
    let meta: serde_json::Value = bounded_json(&file, len)?;
    let page = &meta["page"];
    let bytes = meta["encodedBytes"].as_i64()?;
    if page["pageUrl"].as_str()? != url
        || page["index"].as_u64()? != index as u64
        || !(1..=MAX_IMAGE).contains(&bytes)
    {
        return None;
    }
    // Reject malformed optional GalleryPage fields just as the host decoder does.
    for name in [
        "originalImageUrl",
        "thumbUrl",
        "reloadToken",
        "unscrambleSeed",
        "originalSizeLabel",
    ] {
        if !page[name].is_null() && !page[name].is_string() {
            return None;
        }
    }
    if page.get("imageUrl").is_some_and(|v| !v.is_string()) {
        return None;
    }
    for name in ["width", "height", "stripCount"] {
        if let Some(value) = page.get(name) {
            if !value.is_null() || name == "stripCount" {
                i32::try_from(value.as_i64()?).ok()?;
            }
        }
    }
    Some(bytes)
}

fn inspect(
    folder: &Path,
    index: usize,
    url: &str,
    quality: &str,
    android: bool,
) -> Option<(String, i64, i32)> {
    let base = url.split('?').next()?;
    let mut key = if quality.is_empty() {
        page_key(&format!("{base}#{index}"))
    } else {
        page_key(&format!("{base}#{index}|{quality}"))
    };
    let bytes = page_metadata(folder, &key, index, url).or_else(|| {
        if !quality.is_empty() {
            return None;
        }
        key = page_key(base);
        page_metadata(folder, &key, index, url)
    })?;
    let path = folder.join(format!("{key}.image"));
    if regular(&path)?.len() != bytes as u64 {
        return None;
    }
    let code = image_structure::inspect_file(&path, bytes, 0)?;
    // Android can recognize additional formats using BitmapFactory bounds.
    (code & 1 != 0 || (code == 0 && android)).then_some((key, bytes, code))
}

/// The snapshot of links belongs to DiskBook. Re-reading links.json here
/// could accidentally audit a different revision after a concurrent append.
pub(super) fn audit(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let folder = Path::new(r.text()?);
    let android = flag(&mut r)?;
    let quality = r.text()?;
    let count = r.count()?;
    if !folder.is_absolute()
        || !(1..=100_000).contains(&count)
        || !matches!(quality, "" | "original" | "standard")
    {
        return None;
    }
    let mut out = vec![0; 8];
    put_int(&mut out, count as i32);
    let mut total = 0_i64;
    for index in 1..=count {
        let url = r.text()?;
        if blank(url) {
            put_int(&mut out, 0);
        } else if let Some((key, size, code)) = inspect(folder, index, url, quality, android) {
            total += size;
            put_int(&mut out, 1);
            if android {
                put_text(&mut out, &key);
                out.extend(size.to_be_bytes());
                put_int(&mut out, code);
            }
        } else {
            put_int(&mut out, -1);
        }
    }
    r.finish()?;
    out[..8].copy_from_slice(&total.to_be_bytes());
    Some(out)
}

#[cfg(test)]
mod tests {
    use crate::{media::run, put_int, put_text, wire::Reader};
    use std::{fs, path::PathBuf};

    fn folder(suffix: &str) -> PathBuf {
        let path =
            std::env::temp_dir().join(format!("raven-catalog-{}-{suffix}", std::process::id()));
        fs::create_dir(&path).unwrap();
        path
    }

    #[test]
    fn catalog_preserves_page_order_and_reuses_only_unchanged_manifests() {
        let root = folder("cache");
        let id = "a".repeat(64);
        let dir = root.join(&id);
        fs::create_dir(&dir).unwrap();
        fs::write(dir.join("10.image"), b"x").unwrap();
        fs::write(dir.join("2.image"), b"y").unwrap();
        fs::write(dir.join("book.json"), format!(
            r#"{{"id":"{id}","title":"书","files":["10.image","2.image"],"bytes":2,"importedAt":42,"extra":true}}"#
        )).unwrap();
        let mut input = Vec::new();
        put_text(&mut input, root.to_str().unwrap());
        put_int(&mut input, 0);
        let first = run(748, &input);
        fs::remove_file(dir.join("2.image")).unwrap();
        let missing = run(748, &input);
        let Some(output) = first else {
            fs::remove_dir_all(root).unwrap();
            panic!("catalog frame missing");
        };
        let mut r = Reader(&output);
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some(id.as_str()));
        let length = r.long().unwrap();
        let modified = r.long().unwrap();
        assert_eq!(r.text(), Some("书"));
        assert_eq!(r.long(), Some(2));
        assert_eq!(r.long(), Some(42));
        assert_eq!(r.text(), Some("COMIC"));
        assert_eq!(r.text(), Some(""));
        assert_eq!(r.strings().unwrap(), ["10.image", "2.image"]);
        r.finish().unwrap();
        assert_eq!(missing, Some(vec![0; 4]));
        input.truncate(input.len() - 4);
        put_int(&mut input, 1);
        put_text(&mut input, &id);
        input.extend(length.to_be_bytes());
        input.extend(modified.to_be_bytes());
        let cached = run(748, &input).unwrap();
        input.pop();
        input.push((modified as u8) ^ 1);
        let changed = run(748, &input);
        fs::remove_dir_all(root).unwrap();
        assert_eq!(changed, Some(vec![0; 4]));
        let mut r = Reader(&cached);
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some(id.as_str()));
        assert_eq!(r.long(), Some(0));
        r.finish().unwrap();
    }

    #[test]
    fn scan_rejects_escaped_video_and_oversized_manifest() {
        let root = folder("invalid");
        let id = "d".repeat(64);
        let dir = root.join(&id);
        fs::create_dir(&dir).unwrap();
        fs::write(root.join("movie.mp4"), b"x").unwrap();
        let path = dir.join("book.json");
        fs::write(&path, format!(
            r#"{{"id":"{id}","title":"a","kind":"VIDEO","files":["../movie.mp4"],"bytes":1,"importedAt":1}}"#
        )).unwrap();
        let mut input = Vec::new();
        put_text(&mut input, root.to_str().unwrap());
        put_int(&mut input, 0);
        let traversal = run(748, &input);
        fs::File::create(path)
            .unwrap()
            .set_len(super::MAX_MANIFEST + 1)
            .unwrap();
        let oversized = run(748, &input);
        fs::remove_dir_all(root).unwrap();
        assert_eq!(traversal, Some(vec![0; 4]));
        assert_eq!(oversized, Some(vec![0; 4]));
        input.push(0);
        assert!(run(748, &input).is_none());
    }

    #[test]
    fn android_audit_carries_only_the_key_size_and_container_for_decoder_checks() {
        let root = folder("android");
        let key = super::page_key("img#1|original");
        fs::write(
            root.join(format!("{key}.page.json")),
            r#"{"page":{"index":1,"pageUrl":"img"},"encodedBytes":15}"#,
        )
        .unwrap();
        fs::write(
            root.join(format!("{key}.image")),
            b"BM\x0f\0\0\0\0\0\0\0\x0e\0\0\0\x01",
        )
        .unwrap();
        let mut input = Vec::new();
        put_text(&mut input, root.to_str().unwrap());
        put_int(&mut input, 1);
        put_text(&mut input, "original");
        put_int(&mut input, 1);
        put_text(&mut input, "img");
        let output = run(749, &input).unwrap();
        fs::remove_dir_all(root).unwrap();
        let mut r = Reader(&output);
        assert_eq!(r.long(), Some(15));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some(key.as_str()));
        assert_eq!(r.long(), Some(15));
        assert_eq!(r.int(), Some(11)); // Complete BMP.
        r.finish().unwrap();
    }

    #[test]
    fn audit_separates_absent_links_from_broken_saved_pages() {
        let root = folder("pages");
        let url = "abc?token=1";
        // Pre-index legacy downloads keyed by SHA-256("abc").
        let key = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
        fs::write(
            root.join(format!("{key}.page.json")),
            r#"{"page":{"index":1,"pageUrl":"abc?token=1"},"encodedBytes":15}"#,
        )
        .unwrap();
        fs::write(
            root.join(format!("{key}.image")),
            b"BM\x0f\0\0\0\0\0\0\0\x0e\0\0\0\x01",
        )
        .unwrap();
        let mut input = Vec::new();
        put_text(&mut input, root.to_str().unwrap());
        put_int(&mut input, 0);
        put_text(&mut input, "");
        put_int(&mut input, 4);
        for link in [url, "", " ", url] {
            put_text(&mut input, link);
        }
        let first = run(749, &input);
        fs::write(root.join(format!("{key}.image")), [0; 15]).unwrap();
        let damaged = run(749, &input);
        fs::remove_dir_all(root).unwrap();
        let expected = |values: [i32; 7]| {
            Some(
                values
                    .into_iter()
                    .flat_map(i32::to_be_bytes)
                    .collect::<Vec<_>>(),
            )
        };
        assert_eq!(first, expected([0, 15, 4, 1, 0, 0, -1]));
        assert_eq!(damaged, expected([0, 0, 4, -1, 0, 0, -1]));
        input.pop();
        assert_eq!(run(749, &input), None);
    }
}
