//! Windowed image inspection for offline books, resume and import. Large chunks
//! are skipped using offsets. Neither files nor Java byte arrays are copied in full.
use jni::{
    objects::{JByteArray, JObject, JString},
    sys::{jint, jlong},
    JNIEnv,
};
use std::{
    fs::File,
    io::{Read, Seek, SeekFrom},
    panic::{catch_unwind, AssertUnwindSafe},
    path::Path,
};

const WINDOW: usize = 4096;
const JPEG: i32 = 1;
const PNG: i32 = 2;
const GIF: i32 = 3;
const WEBP: i32 = 4;
const BMP: i32 = 5;
const AVIF: i32 = 6;
const HEIC: i32 = 7;
const HEIF: i32 = 8;

struct Image<F> {
    read: F,
    len: u64,
    start: u64,
    buffer: [u8; WINDOW],
    failed: bool,
}

impl<F: FnMut(u64, &mut [u8]) -> bool> Image<F> {
    fn new(len: u64, read: F) -> Self {
        Self {
            read,
            len,
            start: u64::MAX,
            buffer: [0; WINDOW],
            failed: false,
        }
    }

    fn byte(&mut self, pos: u64) -> Option<u8> {
        if pos >= self.len || self.failed {
            return None;
        }
        if pos < self.start || pos - self.start >= WINDOW as u64 {
            self.start = pos / WINDOW as u64 * WINDOW as u64;
            let count = (self.len - self.start).min(WINDOW as u64) as usize;
            if !(self.read)(self.start, &mut self.buffer[..count]) {
                self.failed = true;
                return None;
            }
        }
        Some(self.buffer[(pos - self.start) as usize])
    }

    fn tag(&mut self, pos: u64, bytes: &[u8]) -> bool {
        bytes
            .iter()
            .enumerate()
            .all(|(i, &v)| self.byte(pos + i as u64) == Some(v))
    }

    fn number(&mut self, pos: u64, n: u64, little: bool) -> Option<u64> {
        let mut v = 0u64;
        for i in 0..n {
            let offset = if little { n - i - 1 } else { i };
            v = (v << 8) | u64::from(self.byte(pos + offset)?);
        }
        Some(v)
    }

    fn heif(&mut self) -> i32 {
        if self.len < 16 || !self.tag(4, b"ftyp") {
            return 0;
        }
        let end = self
            .number(0, 4, false)
            .unwrap_or(0)
            .min(self.len)
            .min(4096);
        if end < 16 {
            return 0;
        }
        let mut kind = 0;
        for pos in std::iter::once(8).chain((16..=end - 4).step_by(4)) {
            let brand = (self.number(pos, 4, false).unwrap_or(0) as u32).to_be_bytes();
            match &brand {
                b"avif" | b"avis" => return AVIF,
                b"heic" | b"heix" | b"hevc" | b"hevx" | b"heim" | b"heis" | b"hevm" | b"hevs" => {
                    kind = HEIC
                }
                b"mif1" | b"msf1" if kind == 0 => kind = HEIF,
                _ => {}
            }
        }
        kind
    }

    fn kind(&mut self) -> i32 {
        if self.tag(0, b"\xff\xd8") {
            JPEG
        } else if self.tag(0, b"\x89PNG\r\n\x1a\n") {
            PNG
        } else if self.tag(0, b"GIF87a") || self.tag(0, b"GIF89a") {
            GIF
        } else if self.tag(0, b"RIFF") && self.tag(8, b"WEBP") {
            WEBP
        } else if self.tag(0, b"BM") {
            BMP
        } else {
            self.heif()
        }
    }

    fn jpeg(&mut self) -> Option<bool> {
        let mut pos = 2;
        while pos + 3 < self.len && self.byte(pos)? == 0xff {
            pos += 1;
            while self.byte(pos)? == 0xff {
                pos += 1;
            }
            let marker = self.byte(pos)?;
            pos += 1;
            if matches!(marker, 1 | 0xd0..=0xd7) {
                continue;
            }
            if marker == 0xd9 {
                return None;
            }
            let size = self.number(pos, 2, false)?;
            if size < 2 || size > self.len - pos {
                return None;
            }
            pos += size;
            if marker == 0xda {
                // Ignore embedded thumbnails before SOS. Accept bounded trailing metadata.
                let lower = pos.max(self.len.saturating_sub(65536));
                for end in (lower..=self.len - 2).rev() {
                    if self.byte(end + 1)? == 0xd9 && self.byte(end)? == 0xff {
                        return Some(true);
                    }
                }
                return None;
            }
        }
        None
    }

    fn png(&mut self) -> Option<bool> {
        let mut pos = 8;
        let mut data = false;
        while pos + 12 <= self.len {
            let n = self.number(pos, 4, false)?;
            if n > self.len - pos - 12 {
                return None;
            }
            data |= self.tag(pos + 4, b"IDAT");
            if self.tag(pos + 4, b"IEND") {
                return Some(data && n == 0 && self.number(pos + 8, 4, false)? == 0xae426082);
            }
            pos += 12 + n;
        }
        None
    }

    fn gif(&mut self) -> Option<bool> {
        fn table(flags: u8) -> u64 {
            if flags & 128 == 0 {
                0
            } else {
                3 << ((flags & 7) + 1)
            }
        }
        let mut pos = 13 + table(self.byte(10)?);
        let mut image = false;
        while pos < self.len {
            let marker = self.byte(pos)?;
            pos += 1;
            match marker {
                0x21 => pos += 1,
                0x2c => {
                    let colors = table(self.byte(pos + 8)?);
                    pos += 9 + colors;
                    if !(2..=12).contains(&self.byte(pos)?) || self.byte(pos + 1)? == 0 {
                        return None;
                    }
                    pos += 1;
                    image = true;
                }
                0x3b => return Some(image),
                _ => return None,
            }
            loop {
                let size = u64::from(self.byte(pos)?);
                pos += 1 + size;
                if size == 0 {
                    break;
                }
            }
        }
        None
    }

    fn webp(&mut self) -> Option<bool> {
        let end = self.number(4, 4, true)? + 8;
        if !(20..=self.len).contains(&end) {
            return None;
        }
        let mut pos = 12;
        while pos + 8 <= end {
            let n = self.number(pos + 4, 4, true)?;
            pos += 8 + n + (n & 1);
        }
        Some(pos == end)
    }

    fn bmp(&mut self) -> Option<bool> {
        let size = self.number(2, 4, true)?;
        let pixels = self.number(10, 4, true)?;
        Some(
            (14..self.len).contains(&pixels)
                && (size == 0 || (pixels + 1..=self.len).contains(&size)),
        )
    }

    fn iso(&mut self) -> Option<bool> {
        let mut pos = 0;
        let mut media = false;
        while pos + 8 <= self.len {
            let size = self.number(pos, 4, false)?;
            let (n, header) = match size {
                0 => (self.len - pos, 8),
                1 => (self.number(pos + 8, 8, false)?, 16),
                _ => (size, 8),
            };
            if n < header || n > self.len - pos {
                return None;
            }
            media |= n > header && (self.tag(pos + 4, b"mdat") || self.tag(pos + 4, b"meta"));
            pos += n;
        }
        Some(media && pos == self.len)
    }

    fn inspect(mut self, mode: i32) -> Option<i32> {
        if !(-2..=3).contains(&mode) || self.len == 0 {
            return None;
        }
        let kind = if mode == -2 { self.heif() } else { self.kind() };
        let complete = if mode < 0 {
            false
        } else {
            match kind {
                JPEG => self.jpeg(),
                PNG => self.png(),
                GIF => self.gif(),
                WEBP => self.webp(),
                BMP => self.bmp(),
                AVIF | HEIF | HEIC => self.iso(),
                _ if mode == 2 => self.iso(),
                _ => Some(mode == 3),
            }
            .unwrap_or(false)
        };
        (!self.failed).then_some(kind * 2 + i32::from(complete))
    }
}

fn inspect_file(path: &Path, expected: i64, mode: i32) -> Option<i32> {
    if expected <= 0 || !path.is_absolute() {
        return None;
    }
    let mut file = File::open(path).ok()?;
    let metadata = file.metadata().ok()?;
    if !metadata.is_file() || metadata.len() != expected as u64 {
        return Some(0);
    }
    let result = Image::new(metadata.len(), |pos, buffer| {
        file.seek(SeekFrom::Start(pos)).is_ok() && file.read_exact(buffer).is_ok()
    })
    .inspect(mode)?;
    if file.metadata().ok()?.len() != metadata.len() {
        return Some(0);
    }
    Some(result)
}

fn checked(operation: i32, action: impl FnOnce() -> Option<i32>) -> i32 {
    let result = catch_unwind(AssertUnwindSafe(action)).ok().flatten();
    #[cfg(feature = "device-metrics")]
    crate::device_metrics::record(operation, result.is_some());
    #[cfg(not(feature = "device-metrics"))]
    let _ = operation;
    result.unwrap_or(-1)
}

#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_media_reader_NativeImageStructure_fileV1(
    mut env: JNIEnv,
    _bridge: JObject,
    path: JString,
    expected: jlong,
    mode: jint,
) -> jint {
    checked(726, || {
        let path: String = env.get_string(&path).ok()?.into();
        inspect_file(Path::new(&path), expected, mode)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_media_reader_NativeImageStructure_bytesV1(
    env: JNIEnv,
    _bridge: JObject,
    bytes: JByteArray,
    mode: jint,
) -> jint {
    checked(727, || {
        let len = env.get_array_length(&bytes).ok()? as u64;
        Image::new(len, |pos, buffer| {
            env.get_byte_array_region(&bytes, pos as jint, bytemuck::cast_slice_mut(buffer))
                .is_ok()
        })
        .inspect(mode)
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn check(bytes: &[u8], mode: i32) -> Option<i32> {
        Image::new(bytes.len() as u64, |offset, buf| {
            let start = offset as usize;
            buf.copy_from_slice(&bytes[start..start + buf.len()]);
            true
        })
        .inspect(mode)
    }

    #[test]
    fn skips_large_png_payload_and_rejects_partial_end_crc() {
        let payload = 4 * 1024 * 1024u32;
        let mut png = b"\x89PNG\r\n\x1a\n".to_vec();
        png.extend(payload.to_be_bytes());
        png.extend(b"IDAT");
        png.resize(png.len() + payload as usize + 4, 0);
        png.extend(b"\x00\x00\x00\x00IEND\xae\x42\x60\x82");
        let mut read = 0;
        let result = Image::new(png.len() as u64, |offset, buf| {
            read += buf.len();
            buf.copy_from_slice(&png[offset as usize..offset as usize + buf.len()]);
            true
        })
        .inspect(0);
        assert_eq!(result, Some(PNG * 2 + 1));
        assert!(read <= 2 * WINDOW);
        png.pop();
        assert_eq!(check(&png, 0), Some(PNG * 2));
    }

    #[test]
    fn ignores_exif_eoi_and_handles_a_cross_window_scan_marker() {
        let mut jpeg = b"\xff\xd8\xff\xe1\x00\x04\xff\xd9\xff\xda\x00\x02".to_vec();
        assert_eq!(check(&jpeg, 0), Some(JPEG * 2));
        jpeg.resize(WINDOW - 1, 0);
        jpeg.extend(b"\xff\xd9");
        assert_eq!(check(&jpeg, 0), Some(JPEG * 2 + 1));
        jpeg.extend(vec![0; 65536]);
        assert_eq!(check(&jpeg, 0), Some(JPEG * 2));
    }

    #[test]
    fn checks_iso_brands_and_extended_lengths() {
        let mut iso = b"\x00\x00\x00\x18ftypmif1\x00\x00\x00\x00heicavif".to_vec();
        assert_eq!(check(&iso, -2), Some(AVIF * 2));
        assert_eq!(check(&iso, 0), Some(AVIF * 2));
        iso.extend(b"\x00\x00\x00\x01mdat");
        iso.extend(17u64.to_be_bytes());
        iso.push(42);
        assert_eq!(check(&iso, 0), Some(AVIF * 2 + 1));
        iso.pop();
        assert_eq!(check(&iso, 0), Some(AVIF * 2));
        assert_eq!(check(b"unknown", 1), Some(0));
        assert_eq!(check(b"unknown", 3), Some(1));
    }

    #[test]
    fn checks_gif_subblocks_webp_padding_and_bitmap_ranges() {
        let gif=b"GIF89a\x01\x00\x01\x00\x00\x00\x00\x2c\x00\x00\x00\x00\x01\x00\x01\x00\x00\x02\x01\x44\x00\x3b";
        let webp = b"RIFF\x0e\x00\x00\x00WEBPVP8 \x01\x00\x00\x00\x42\x00";
        let bmp = b"BM\x0f\x00\x00\x00\x00\x00\x00\x00\x0e\x00\x00\x00\x01";
        for (bytes, kind) in [
            (gif.as_slice(), GIF),
            (webp.as_slice(), WEBP),
            (bmp.as_slice(), BMP),
        ] {
            assert_eq!(check(bytes, 0), Some(kind * 2 + 1));
            for length in 1..bytes.len() {
                assert_eq!(check(&bytes[..length], 0).unwrap() & 1, 0);
            }
        }
        assert_eq!(Image::new(16, |_, _| false).inspect(0), None);
    }
}
