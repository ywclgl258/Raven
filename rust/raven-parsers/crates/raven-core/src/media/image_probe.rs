//! Zero-copy image container probe (op 743).
//!
//! Reuses the windowed container parser in `image_structure` so multi-megabyte gallery pages
//! never enter memory and large ISO BMFF (`avif`/`heic`/`heif`) files validate accurately.
use super::image_structure;
use crate::wire::Reader;
use crate::{put_int, put_text};
use std::fs::File;
use std::path::Path;

/// The verdict for one image file.
pub struct Probe {
    /// True when the size fits the limit and the container is structurally complete.
    pub valid: bool,
    /// Container name, or `unknown` when no known container matched.
    pub format: &'static str,
    /// Size of the file on disk.
    pub size_bytes: i64,
}

impl Probe {
    fn invalid(format: &'static str, size_bytes: i64) -> Self {
        Self {
            valid: false,
            format,
            size_bytes,
        }
    }
}

fn format_name(kind: i32) -> &'static str {
    match kind {
        1 => "jpeg",
        2 => "png",
        3 => "gif",
        4 => "webp",
        5 => "bmp",
        6 => "avif",
        7 => "heic",
        8 => "heif",
        _ => "unknown",
    }
}

/// Probes one file using windowed reads without loading its body into memory.
pub fn probe_file(path: &Path, max_bytes: i64) -> Probe {
    let Ok(mut file) = File::open(path) else {
        return Probe::invalid("unknown", 0);
    };
    let Ok(metadata) = file.metadata() else {
        return Probe::invalid("unknown", 0);
    };
    if !metadata.is_file() {
        return Probe::invalid("unknown", i64::try_from(metadata.len()).unwrap_or(i64::MAX));
    }
    let len = metadata.len();
    let size_bytes = i64::try_from(len).unwrap_or(i64::MAX);
    if len == 0 {
        return Probe::invalid("unknown", 0);
    }
    let Some(code) = image_structure::inspect_open_file(&mut file, len, 0) else {
        return Probe::invalid("unknown", size_bytes);
    };
    let format = format_name(code >> 1);
    let complete = (code & 1) != 0;
    let within_limit = max_bytes > 0 && len <= max_bytes as u64;
    Probe {
        valid: within_limit && complete,
        format,
        size_bytes,
    }
}

/// Handles one probe request: `(path: text, max_bytes: long)` -> `(valid: int, format: text, size_bytes: long)`.
pub(super) fn run(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let path = r.text()?;
    let max_bytes = r.long()?;
    r.finish()?;
    if path.is_empty() || max_bytes <= 0 {
        return None;
    }
    let probe = probe_file(Path::new(path), max_bytes);
    let mut out = Vec::new();
    put_int(&mut out, i32::from(probe.valid));
    put_text(&mut out, probe.format);
    out.extend_from_slice(&probe.size_bytes.to_be_bytes());
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::fs;
    use std::sync::atomic::{AtomicU64, Ordering};

    static COUNTER: AtomicU64 = AtomicU64::new(0);

    fn temp_file(name: &str, bytes: &[u8]) -> std::path::PathBuf {
        let id = COUNTER.fetch_add(1, Ordering::Relaxed);
        let path =
            std::env::temp_dir().join(format!("raven-probe-{}-{id}-{name}", std::process::id()));
        fs::write(&path, bytes).unwrap();
        path
    }

    fn jpeg() -> Vec<u8> {
        let mut bytes = vec![0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x04, 0x4A, 0x46];
        bytes.extend_from_slice(&[0xFF, 0xDA, 0x00, 0x02]);
        bytes.extend_from_slice(&[0xFF, 0xD9]);
        bytes
    }

    fn png() -> Vec<u8> {
        let mut bytes = b"\x89PNG\r\n\x1a\n".to_vec();
        bytes.extend_from_slice(&4u32.to_be_bytes());
        bytes.extend_from_slice(b"IDAT");
        bytes.extend_from_slice(&[1, 2, 3, 4, 0, 0, 0, 0]);
        bytes.extend_from_slice(&[0, 0, 0, 0]);
        bytes.extend_from_slice(b"IEND\xae\x42\x60\x82");
        bytes
    }

    fn gif() -> Vec<u8> {
        b"GIF89a\x01\x00\x01\x00\x00\x00\x00\x2c\x00\x00\x00\x00\x01\x00\x01\x00\x00\x02\x01\x44\x00\x3b".to_vec()
    }

    fn webp() -> Vec<u8> {
        b"RIFF\x0e\x00\x00\x00WEBPVP8 \x01\x00\x00\x00\x42\x00".to_vec()
    }

    fn bmp() -> Vec<u8> {
        b"BM\x0f\x00\x00\x00\x00\x00\x00\x00\x0e\x00\x00\x00\x01".to_vec()
    }

    fn iso(brand: &[u8; 4], mdat_payload_len: usize) -> Vec<u8> {
        let mut bytes = 16u32.to_be_bytes().to_vec();
        bytes.extend_from_slice(b"ftyp");
        bytes.extend_from_slice(brand);
        bytes.extend_from_slice(&[0, 0, 0, 0]);
        let box_len = (8 + mdat_payload_len) as u32;
        bytes.extend_from_slice(&box_len.to_be_bytes());
        bytes.extend_from_slice(b"mdat");
        bytes.resize(bytes.len() + mdat_payload_len, 0x5A);
        bytes
    }

    #[test]
    fn accepts_all_complete_containers_including_large_avif() {
        let large_avif = iso(b"avif", 12 * 1024);
        for (bytes, name) in [
            (jpeg(), "jpeg"),
            (png(), "png"),
            (gif(), "gif"),
            (webp(), "webp"),
            (bmp(), "bmp"),
            (large_avif, "avif"),
            (iso(b"heic", 12), "heic"),
            (iso(b"mif1", 12), "heif"),
        ] {
            let path = temp_file(name, &bytes);
            let probe = probe_file(&path, 64 * 1024);
            fs::remove_file(&path).ok();
            assert!(probe.valid, "{name} should be valid");
            assert_eq!(probe.format, name);
            assert_eq!(probe.size_bytes, bytes.len() as i64);
        }
    }

    #[test]
    fn rejects_truncated_containers() {
        let jpeg = jpeg();
        let png = png();
        let gif = gif();
        let webp = webp();
        let bmp = bmp();
        let avif = iso(b"avif", 1024);
        for (bytes, name) in [
            (&jpeg[..jpeg.len() - 2], "jpeg"),
            (&png[..png.len() - 12], "png"),
            (&gif[..gif.len() - 1], "gif"),
            (&webp[..webp.len() - 4], "webp"),
            (&bmp[..bmp.len() - 1], "bmp"),
            (&avif[..avif.len() - 1], "avif"),
        ] {
            let path = temp_file(name, bytes);
            let probe = probe_file(&path, 64 * 1024);
            fs::remove_file(&path).ok();
            assert!(!probe.valid, "{name} should be rejected");
            assert_eq!(probe.format, name);
        }
    }

    #[test]
    fn rejects_html_masquerading_as_an_image() {
        let path = temp_file("html", b"<!DOCTYPE html><html><body>blocked</body></html>");
        let probe = probe_file(&path, 1024);
        fs::remove_file(&path).ok();
        assert!(!probe.valid);
        assert_eq!(probe.format, "unknown");
    }

    #[test]
    fn rejects_oversized_empty_and_missing_files() {
        let bytes = png();
        let path = temp_file("limit", &bytes);
        let probe = probe_file(&path, bytes.len() as i64 - 1);
        fs::remove_file(&path).ok();
        assert!(!probe.valid);
        assert_eq!(probe.format, "png");
        assert_eq!(probe.size_bytes, bytes.len() as i64);

        let empty = temp_file("empty", b"");
        let probe = probe_file(&empty, 1024);
        fs::remove_file(&empty).ok();
        assert!(!probe.valid);
        assert_eq!(probe.size_bytes, 0);

        let missing = probe_file(Path::new("/definitely/missing/raven-probe.png"), 1024);
        assert!(!missing.valid);
        assert_eq!(missing.format, "unknown");
        assert_eq!(missing.size_bytes, 0);
    }

    #[test]
    fn op_743_round_trips_verdict_frame_and_rejects_bad_input() {
        let bytes = png();
        let path = temp_file("op", &bytes);
        let mut request = Vec::new();
        put_text(&mut request, path.to_string_lossy().as_ref());
        request.extend_from_slice(&1024i64.to_be_bytes());
        let frame = crate::media::run(743, &request).unwrap();
        fs::remove_file(&path).ok();

        let mut reader = Reader(&frame);
        assert_eq!(reader.int(), Some(1));
        assert_eq!(reader.text(), Some("png"));
        assert_eq!(reader.long(), Some(bytes.len() as i64));
        assert!(reader.finish().is_some());

        let mut bad = Vec::new();
        put_text(&mut bad, "");
        bad.extend_from_slice(&1024i64.to_be_bytes());
        assert_eq!(crate::media::run(743, &bad), None);

        let mut bad_limit = Vec::new();
        put_text(&mut bad_limit, "x.png");
        bad_limit.extend_from_slice(&0i64.to_be_bytes());
        assert_eq!(crate::media::run(743, &bad_limit), None);
    }
}
