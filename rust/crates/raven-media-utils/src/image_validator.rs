use std::fs::File;
use std::io::{Cursor, Read, Seek, SeekFrom};
use std::path::Path;

use serde::{Deserialize, Serialize};

use crate::error::MediaUtilsError;

/// Default maximum validated image file size (24 MiB), matching v1 `ImageStructureValidator`.
pub const MAX_VALIDATED_IMAGE_BYTES: u64 = 24 * 1024 * 1024;

/// Default maximum decode pixel budget (4 MP), matching v1 `ImageStructureValidator`.
pub const DEFAULT_MAX_DECODE_PIXELS: u64 = 4_000_000;

/// Lowercase image file extensions accepted for gallery pages and CBZ imports.
pub const SUPPORTED_IMAGE_EXTENSIONS: &[&str] = &[
    "jpg", "jpeg", "png", "webp", "gif", "bmp", "avif", "heif", "heic",
];

const PNG_SIGNATURE: [u8; 8] = [0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A];
const PNG_IEND_CRC: u32 = 0xAE42_6082;
const JPEG_EOI_TAIL_WINDOW: u64 = 64 * 1024;
const CONTAINER_BUF_SIZE: usize = 4096;
const ISO_FTYP_SCAN_CAP: u64 = 4096;

/// Supported image container formats recognized by structural inspection.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum ImageFormat {
    Jpeg,
    Png,
    Gif,
    Webp,
    Bmp,
    Avif,
    Heif,
}

impl ImageFormat {
    /// Returns the canonical MIME type string for this container format.
    pub fn mime_type(self) -> &'static str {
        match self {
            Self::Jpeg => "image/jpeg",
            Self::Png => "image/png",
            Self::Gif => "image/gif",
            Self::Webp => "image/webp",
            Self::Bmp => "image/bmp",
            Self::Avif => "image/avif",
            Self::Heif => "image/heif",
        }
    }

    /// Returns the canonical lowercase file extension (without leading dot).
    pub fn default_extension(self) -> &'static str {
        match self {
            Self::Jpeg => "jpg",
            Self::Png => "png",
            Self::Gif => "gif",
            Self::Webp => "webp",
            Self::Bmp => "bmp",
            Self::Avif => "avif",
            Self::Heif => "heic",
        }
    }
}

/// Checks whether a filename ends with a supported gallery image extension (case-insensitive).
pub fn is_supported_image_name(name: &str) -> bool {
    let Some((_, ext)) = name.rsplit_once('.') else {
        return false;
    };
    let lower = ext.to_ascii_lowercase();
    SUPPORTED_IMAGE_EXTENSIONS.contains(&lower.as_str())
}

/// Power-of-two sample size keeping decoded pixels within `max_pixels`, matching v1.
pub fn compute_in_sample_size(width: u32, height: u32, max_pixels: u64) -> u32 {
    if width == 0 || height == 0 || max_pixels == 0 {
        return 1;
    }
    let w = width as u64;
    let h = height as u64;
    let mut sample: u32 = 1;
    while sample <= i32::MAX as u32 / 2 {
        let s = sample as u64;
        let sw = w.saturating_add(s - 1) / s;
        let sh = h.saturating_add(s - 1) / s;
        if sw.saturating_mul(sh) <= max_pixels {
            break;
        }
        sample *= 2;
    }
    sample
}

/// Power-of-two thumbnail sample size, matching v1 `ImageStructureValidator`.
pub fn compute_thumbnail_sample_size(long_edge: u32, target_size_px: u32) -> u32 {
    if long_edge == 0 || target_size_px == 0 {
        return 1;
    }
    let mut sample: u32 = 1;
    while long_edge / sample / 2 >= target_size_px {
        sample *= 2;
    }
    sample
}

/// Computes a scaled thumbnail edge length >= 1, matching v1 `ImageStructureValidator`.
pub fn compute_thumbnail_edge(edge: u32, long_edge: u32, target_size_px: u32) -> u32 {
    if edge == 0 || long_edge == 0 || target_size_px == 0 {
        return 1;
    }
    let scaled = (edge as u64).saturating_mul(long_edge.min(target_size_px) as u64) / long_edge as u64;
    scaled.max(1).min(u32::MAX as u64) as u32
}

/// Detects the image container format from raw header bytes without decoding pixels.
pub fn detect_format(bytes: &[u8]) -> Option<ImageFormat> {
    if bytes.is_empty() {
        return None;
    }
    let mut reader = BufferedContainer::new(Cursor::new(bytes), bytes.len() as u64);
    reader.detect_format().ok().flatten()
}

/// Validates image container structure from raw bytes using [`MAX_VALIDATED_IMAGE_BYTES`].
pub fn validate_image_bytes(bytes: &[u8]) -> Result<ImageFormat, MediaUtilsError> {
    validate_image_bytes_with_limit(bytes, MAX_VALIDATED_IMAGE_BYTES)
}

/// Validates image container structure from raw bytes with an explicit maximum byte cap.
pub fn validate_image_bytes_with_limit(
    bytes: &[u8],
    max_bytes: u64,
) -> Result<ImageFormat, MediaUtilsError> {
    if bytes.is_empty() {
        return Err(MediaUtilsError::EmptyInput);
    }
    let len = bytes.len() as u64;
    if len > max_bytes {
        return Err(MediaUtilsError::SizeLimitExceeded {
            actual: len,
            limit: max_bytes,
        });
    }
    let mut reader = BufferedContainer::new(Cursor::new(bytes), len);
    reader.validate()
}

/// Validates an image file on disk using [`MAX_VALIDATED_IMAGE_BYTES`].
/// Checks file size metadata before reading container bytes.
pub fn validate_image_file(path: &Path) -> Result<ImageFormat, MediaUtilsError> {
    validate_image_file_with_limit(path, MAX_VALIDATED_IMAGE_BYTES)
}

/// Validates an image file on disk with an explicit maximum byte cap.
/// Checks file metadata before opening/seeking through container headers.
pub fn validate_image_file_with_limit(
    path: &Path,
    max_bytes: u64,
) -> Result<ImageFormat, MediaUtilsError> {
    let meta = std::fs::metadata(path)?;
    if !meta.is_file() {
        return Err(MediaUtilsError::InvalidInput(format!(
            "path is not a regular file: {}",
            path.display()
        )));
    }
    let len = meta.len();
    if len == 0 {
        return Err(MediaUtilsError::EmptyInput);
    }
    if len > max_bytes {
        return Err(MediaUtilsError::SizeLimitExceeded {
            actual: len,
            limit: max_bytes,
        });
    }
    let file = File::open(path)?;
    let mut reader = BufferedContainer::new(file, len);
    reader.validate()
}

struct BufferedContainer<R> {
    inner: R,
    length: u64,
    buffer: [u8; CONTAINER_BUF_SIZE],
    buf_start: u64,
    buf_end: u64,
}

impl<R: Read + Seek> BufferedContainer<R> {
    fn new(inner: R, length: u64) -> Self {
        Self {
            inner,
            length,
            buffer: [0u8; CONTAINER_BUF_SIZE],
            buf_start: u64::MAX,
            buf_end: 0,
        }
    }

    fn fill_at(&mut self, offset: u64) -> Result<(), MediaUtilsError> {
        let block_start = (offset / CONTAINER_BUF_SIZE as u64) * CONTAINER_BUF_SIZE as u64;
        let count = (self.length - block_start).min(CONTAINER_BUF_SIZE as u64) as usize;
        self.inner.seek(SeekFrom::Start(block_start))?;
        self.inner.read_exact(&mut self.buffer[..count])?;
        self.buf_start = block_start;
        self.buf_end = block_start + count as u64;
        Ok(())
    }

    fn read_byte(&mut self, offset: u64) -> Result<Option<u8>, MediaUtilsError> {
        if offset >= self.length {
            return Ok(None);
        }
        if offset < self.buf_start || offset >= self.buf_end {
            self.fill_at(offset)?;
        }
        let idx = (offset - self.buf_start) as usize;
        Ok(Some(self.buffer[idx]))
    }

    fn read_exact_at(&mut self, offset: u64, out: &mut [u8]) -> Result<bool, MediaUtilsError> {
        let Some(end) = offset.checked_add(out.len() as u64) else {
            return Ok(false);
        };
        if end > self.length {
            return Ok(false);
        }
        // Fast path when fully contained in the current window.
        if offset >= self.buf_start && end <= self.buf_end {
            let start = (offset - self.buf_start) as usize;
            let stop = start + out.len();
            out.copy_from_slice(&self.buffer[start..stop]);
            return Ok(true);
        }
        for (i, slot) in out.iter_mut().enumerate() {
            match self.read_byte(offset + i as u64)? {
                Some(b) => *slot = b,
                None => return Ok(false),
            }
        }
        Ok(true)
    }

    fn read_u16_be(&mut self, offset: u64) -> Result<Option<u16>, MediaUtilsError> {
        let mut buf = [0u8; 2];
        if !self.read_exact_at(offset, &mut buf)? {
            return Ok(None);
        }
        Ok(Some(u16::from_be_bytes(buf)))
    }

    fn read_u16_le(&mut self, offset: u64) -> Result<Option<u16>, MediaUtilsError> {
        let mut buf = [0u8; 2];
        if !self.read_exact_at(offset, &mut buf)? {
            return Ok(None);
        }
        Ok(Some(u16::from_le_bytes(buf)))
    }

    fn read_u32_be(&mut self, offset: u64) -> Result<Option<u32>, MediaUtilsError> {
        let mut buf = [0u8; 4];
        if !self.read_exact_at(offset, &mut buf)? {
            return Ok(None);
        }
        Ok(Some(u32::from_be_bytes(buf)))
    }

    fn read_u32_le(&mut self, offset: u64) -> Result<Option<u32>, MediaUtilsError> {
        let mut buf = [0u8; 4];
        if !self.read_exact_at(offset, &mut buf)? {
            return Ok(None);
        }
        Ok(Some(u32::from_le_bytes(buf)))
    }

    fn read_i32_le(&mut self, offset: u64) -> Result<Option<i32>, MediaUtilsError> {
        let mut buf = [0u8; 4];
        if !self.read_exact_at(offset, &mut buf)? {
            return Ok(None);
        }
        Ok(Some(i32::from_le_bytes(buf)))
    }

    fn read_u64_be(&mut self, offset: u64) -> Result<Option<u64>, MediaUtilsError> {
        let mut buf = [0u8; 8];
        if !self.read_exact_at(offset, &mut buf)? {
            return Ok(None);
        }
        Ok(Some(u64::from_be_bytes(buf)))
    }

    fn matches_bytes(&mut self, offset: u64, expected: &[u8]) -> Result<bool, MediaUtilsError> {
        if offset.checked_add(expected.len() as u64).is_none_or(|e| e > self.length) {
            return Ok(false);
        }
        for (i, &want) in expected.iter().enumerate() {
            if self.read_byte(offset + i as u64)? != Some(want) {
                return Ok(false);
            }
        }
        Ok(true)
    }

    fn detect_format(&mut self) -> Result<Option<ImageFormat>, MediaUtilsError> {
        if self.matches_bytes(0, &[0xFF, 0xD8])? {
            return Ok(Some(ImageFormat::Jpeg));
        }
        if self.matches_bytes(0, &PNG_SIGNATURE)? {
            return Ok(Some(ImageFormat::Png));
        }
        if self.matches_bytes(0, b"GIF87a")? || self.matches_bytes(0, b"GIF89a")? {
            return Ok(Some(ImageFormat::Gif));
        }
        if self.matches_bytes(0, b"RIFF")? && self.matches_bytes(8, b"WEBP")? {
            return Ok(Some(ImageFormat::Webp));
        }
        if self.matches_bytes(0, b"BM")? {
            return Ok(Some(ImageFormat::Bmp));
        }
        self.detect_iso_format()
    }

    fn detect_iso_format(&mut self) -> Result<Option<ImageFormat>, MediaUtilsError> {
        if self.length < 16 || !self.matches_bytes(4, b"ftyp")? {
            return Ok(None);
        }
        let Some(box_size) = self.read_u32_be(0)? else {
            return Ok(None);
        };
        let end = (box_size as u64).min(self.length).min(ISO_FTYP_SCAN_CAP);
        if end < 16 {
            return Ok(None);
        }

        let mut brands = Vec::with_capacity(16);
        let mut major = [0u8; 4];
        if self.read_exact_at(8, &mut major)? {
            brands.push(major);
        }
        let mut pos = 16u64;
        while pos + 4 <= end {
            let mut compat = [0u8; 4];
            if !self.read_exact_at(pos, &mut compat)? {
                break;
            }
            brands.push(compat);
            pos += 4;
        }

        // Priority matches v1 ImageContainerStructure.heifMime(): avif/avis before heic/mif1.
        if brands.iter().any(|b| matches!(b, b"avif" | b"avis")) {
            return Ok(Some(ImageFormat::Avif));
        }
        if brands.iter().any(|b| {
            matches!(
                b,
                b"heic"
                    | b"heix"
                    | b"hevc"
                    | b"hevx"
                    | b"heim"
                    | b"heis"
                    | b"hevm"
                    | b"hevs"
                    | b"mif1"
                    | b"msf1"
            )
        }) {
            return Ok(Some(ImageFormat::Heif));
        }
        Ok(None)
    }

    fn validate(&mut self) -> Result<ImageFormat, MediaUtilsError> {
        let Some(format) = self.detect_format()? else {
            return Err(MediaUtilsError::UnsupportedImageFormat);
        };
        match format {
            ImageFormat::Jpeg => self.validate_jpeg()?,
            ImageFormat::Png => self.validate_png()?,
            ImageFormat::Gif => self.validate_gif()?,
            ImageFormat::Webp => self.validate_webp()?,
            ImageFormat::Bmp => self.validate_bmp()?,
            ImageFormat::Avif | ImageFormat::Heif => self.validate_iso_boxes(format)?,
        }
        Ok(format)
    }

    fn validate_jpeg(&mut self) -> Result<(), MediaUtilsError> {
        let mut offset = 2u64;
        while offset.saturating_add(3) < self.length {
            if self.read_byte(offset)? != Some(0xFF) {
                return Err(MediaUtilsError::InvalidImageStructure {
                    format: "jpeg",
                    reason: "expected marker prefix 0xFF",
                });
            }
            offset += 1;
            // Skip optional fill bytes (0xFF).
            while self.read_byte(offset)? == Some(0xFF) {
                offset += 1;
            }
            let Some(marker) = self.read_byte(offset)? else {
                return Err(MediaUtilsError::InvalidImageStructure {
                    format: "jpeg",
                    reason: "truncated marker byte",
                });
            };
            offset += 1;

            // Standalone markers without length: TEM (0x01) and RST0..RST7 (0xD0..=0xD7).
            if marker == 0x01 || (0xD0..=0xD7).contains(&marker) {
                continue;
            }
            if marker == 0xD9 {
                return Err(MediaUtilsError::InvalidImageStructure {
                    format: "jpeg",
                    reason: "encountered EOI before SOS",
                });
            }
            let Some(seg_size) = self.read_u16_be(offset)? else {
                return Err(MediaUtilsError::InvalidImageStructure {
                    format: "jpeg",
                    reason: "truncated segment length",
                });
            };
            let seg_size = seg_size as u64;
            if seg_size < 2 || seg_size > self.length.saturating_sub(offset) {
                return Err(MediaUtilsError::InvalidImageStructure {
                    format: "jpeg",
                    reason: "segment length out of bounds",
                });
            }
            offset += seg_size;

            if marker == 0xDA {
                // Start of Scan found; search trailing window for EOI (FF D9).
                if self.find_jpeg_eoi(offset)? {
                    return Ok(());
                }
                return Err(MediaUtilsError::InvalidImageStructure {
                    format: "jpeg",
                    reason: "missing trailing EOI marker after SOS",
                });
            }
        }
        Err(MediaUtilsError::InvalidImageStructure {
            format: "jpeg",
            reason: "missing SOS marker",
        })
    }

    fn find_jpeg_eoi(&mut self, min_offset: u64) -> Result<bool, MediaUtilsError> {
        if self.length < 2 || min_offset > self.length - 2 {
            return Ok(false);
        }
        let search_floor = min_offset.max(self.length.saturating_sub(JPEG_EOI_TAIL_WINDOW));
        let mut high = self.length;
        let mut next_first_byte: Option<u8> = None;
        let mut chunk = [0u8; CONTAINER_BUF_SIZE];

        while high > search_floor {
            let chunk_start = high.saturating_sub(CONTAINER_BUF_SIZE as u64).max(search_floor);
            let chunk_len = (high - chunk_start) as usize;
            self.inner.seek(SeekFrom::Start(chunk_start))?;
            self.inner.read_exact(&mut chunk[..chunk_len])?;

            // Check pair straddling the boundary between this chunk and the previous higher chunk.
            if let Some(after) = next_first_byte {
                if chunk[chunk_len - 1] == 0xFF && after == 0xD9 {
                    return Ok(true);
                }
            }
            // Scan pairs inside the chunk backwards.
            if chunk_len >= 2 {
                for i in (0..chunk_len - 1).rev() {
                    if chunk[i] == 0xFF && chunk[i + 1] == 0xD9 {
                        return Ok(true);
                    }
                }
            }
            next_first_byte = Some(chunk[0]);
            high = chunk_start;
        }
        Ok(false)
    }

    fn validate_png(&mut self) -> Result<(), MediaUtilsError> {
        let mut offset = 8u64;
        let mut saw_idat = false;
        while offset.checked_add(12).is_some_and(|e| e <= self.length) {
            let Some(chunk_len) = self.read_u32_be(offset)? else {
                return Err(MediaUtilsError::InvalidImageStructure {
                    format: "png",
                    reason: "truncated chunk length",
                });
            };
            let chunk_len = chunk_len as u64;
            let available = self.length - offset - 12;
            if chunk_len > available {
                return Err(MediaUtilsError::InvalidImageStructure {
                    format: "png",
                    reason: "chunk extends past EOF",
                });
            }
            let mut chunk_type = [0u8; 4];
            if !self.read_exact_at(offset + 4, &mut chunk_type)? {
                return Err(MediaUtilsError::InvalidImageStructure {
                    format: "png",
                    reason: "truncated chunk type",
                });
            }
            if &chunk_type == b"IDAT" {
                saw_idat = true;
            }
            if &chunk_type == b"IEND" {
                if !saw_idat {
                    return Err(MediaUtilsError::InvalidImageStructure {
                        format: "png",
                        reason: "IEND reached before any IDAT chunk",
                    });
                }
                if chunk_len != 0 {
                    return Err(MediaUtilsError::InvalidImageStructure {
                        format: "png",
                        reason: "IEND chunk must have zero length",
                    });
                }
                let crc = self.read_u32_be(offset + 8)?;
                if crc != Some(PNG_IEND_CRC) {
                    return Err(MediaUtilsError::InvalidImageStructure {
                        format: "png",
                        reason: "invalid IEND CRC",
                    });
                }
                return Ok(());
            }
            offset = offset
                .checked_add(chunk_len)
                .and_then(|v| v.checked_add(12))
                .ok_or(MediaUtilsError::InvalidImageStructure {
                    format: "png",
                    reason: "chunk offset overflow",
                })?;
        }
        Err(MediaUtilsError::InvalidImageStructure {
            format: "png",
            reason: "missing IEND chunk",
        })
    }

    fn validate_gif(&mut self) -> Result<(), MediaUtilsError> {
        if self.length < 14 {
            return Err(MediaUtilsError::InvalidImageStructure {
                format: "gif",
                reason: "truncated header",
            });
        }
        let Some(gct_flags) = self.read_byte(10)? else {
            return Err(MediaUtilsError::InvalidImageStructure {
                format: "gif",
                reason: "missing logical screen descriptor flags",
            });
        };
        let mut offset = 13u64 + gif_color_table_bytes(gct_flags);
        let mut saw_image = false;

        while offset < self.length {
            let Some(introducer) = self.read_byte(offset)? else {
                break;
            };
            offset += 1;
            match introducer {
                0x21 => {
                    if offset >= self.length {
                        return Err(MediaUtilsError::InvalidImageStructure {
                            format: "gif",
                            reason: "truncated extension block",
                        });
                    }
                    offset = self.skip_gif_sub_blocks(offset + 1)?;
                }
                0x2C => {
                    offset = self.skip_gif_image(offset)?;
                    saw_image = true;
                }
                0x3B => {
                    return if saw_image {
                        Ok(())
                    } else {
                        Err(MediaUtilsError::InvalidImageStructure {
                            format: "gif",
                            reason: "trailer reached before any image block",
                        })
                    };
                }
                _ => {
                    return Err(MediaUtilsError::InvalidImageStructure {
                        format: "gif",
                        reason: "unexpected block introducer",
                    });
                }
            }
        }
        Err(MediaUtilsError::InvalidImageStructure {
            format: "gif",
            reason: "missing 0x3B trailer terminator",
        })
    }

    fn skip_gif_sub_blocks(&mut self, start: u64) -> Result<u64, MediaUtilsError> {
        let mut pos = start;
        while pos < self.length {
            let Some(count) = self.read_byte(pos)? else {
                break;
            };
            pos += 1;
            if count == 0 {
                return Ok(pos);
            }
            let count = count as u64;
            if count > self.length.saturating_sub(pos) {
                return Err(MediaUtilsError::InvalidImageStructure {
                    format: "gif",
                    reason: "sub-block extends past EOF",
                });
            }
            pos += count;
        }
        Err(MediaUtilsError::InvalidImageStructure {
            format: "gif",
            reason: "unterminated sub-block sequence",
        })
    }

    fn skip_gif_image(&mut self, offset: u64) -> Result<u64, MediaUtilsError> {
        if offset.saturating_add(9) >= self.length {
            return Err(MediaUtilsError::InvalidImageStructure {
                format: "gif",
                reason: "truncated image descriptor",
            });
        }
        let Some(flags) = self.read_byte(offset + 8)? else {
            return Err(MediaUtilsError::InvalidImageStructure {
                format: "gif",
                reason: "missing image descriptor flags",
            });
        };
        let start = offset + 9 + gif_color_table_bytes(flags);
        if start.saturating_add(1) >= self.length {
            return Err(MediaUtilsError::InvalidImageStructure {
                format: "gif",
                reason: "truncated image LZW data",
            });
        }
        let Some(lzw_min_code_size) = self.read_byte(start)? else {
            return Err(MediaUtilsError::InvalidImageStructure {
                format: "gif",
                reason: "missing LZW minimum code size",
            });
        };
        let Some(first_sub_block) = self.read_byte(start + 1)? else {
            return Err(MediaUtilsError::InvalidImageStructure {
                format: "gif",
                reason: "missing first image data sub-block",
            });
        };
        if !(2..=12).contains(&lzw_min_code_size) || first_sub_block == 0 {
            return Err(MediaUtilsError::InvalidImageStructure {
                format: "gif",
                reason: "invalid LZW image stream header",
            });
        }
        self.skip_gif_sub_blocks(start + 1)
    }

    fn validate_webp(&mut self) -> Result<(), MediaUtilsError> {
        let Some(riff_size) = self.read_u32_le(4)? else {
            return Err(MediaUtilsError::InvalidImageStructure {
                format: "webp",
                reason: "truncated RIFF size",
            });
        };
        let riff_size = riff_size as u64;
        if riff_size < 12 {
            return Err(MediaUtilsError::InvalidImageStructure {
                format: "webp",
                reason: "RIFF size smaller than minimum WebP header",
            });
        }
        let end = riff_size
            .checked_add(8)
            .ok_or(MediaUtilsError::InvalidImageStructure {
                format: "webp",
                reason: "RIFF end offset overflow",
            })?;
        if end < 20 || end > self.length {
            return Err(MediaUtilsError::InvalidImageStructure {
                format: "webp",
                reason: "declared RIFF size extends past EOF",
            });
        }
        let mut offset = 12u64;
        while offset.saturating_add(8) <= end {
            let Some(chunk_size) = self.read_u32_le(offset + 4)? else {
                return Err(MediaUtilsError::InvalidImageStructure {
                    format: "webp",
                    reason: "truncated chunk header",
                });
            };
            let chunk_size = chunk_size as u64;
            let padded = chunk_size
                .checked_add(chunk_size & 1)
                .ok_or(MediaUtilsError::InvalidImageStructure {
                    format: "webp",
                    reason: "chunk padding overflow",
                })?;
            offset = offset
                .checked_add(8)
                .and_then(|v| v.checked_add(padded))
                .ok_or(MediaUtilsError::InvalidImageStructure {
                    format: "webp",
                    reason: "chunk offset overflow",
                })?;
        }
        if offset == end {
            Ok(())
        } else {
            Err(MediaUtilsError::InvalidImageStructure {
                format: "webp",
                reason: "chunk boundary does not match RIFF container size",
            })
        }
    }

    fn validate_bmp(&mut self) -> Result<(), MediaUtilsError> {
        let Some(file_size) = self.read_u32_le(2)? else {
            return Err(MediaUtilsError::InvalidImageStructure {
                format: "bmp",
                reason: "truncated file size header",
            });
        };
        let Some(pixel_offset) = self.read_u32_le(10)? else {
            return Err(MediaUtilsError::InvalidImageStructure {
                format: "bmp",
                reason: "truncated pixel offset header",
            });
        };
        let file_size = file_size as u64;
        let pixel_offset = pixel_offset as u64;
        if pixel_offset < 14 || pixel_offset >= self.length {
            return Err(MediaUtilsError::InvalidImageStructure {
                format: "bmp",
                reason: "invalid pixel data offset",
            });
        }
        if file_size != 0 && (file_size <= pixel_offset || file_size > self.length) {
            return Err(MediaUtilsError::InvalidImageStructure {
                format: "bmp",
                reason: "declared file size inconsistent with buffer length",
            });
        }
        // Validate DIB dimensions when a standard BITMAPCOREHEADER or BITMAPINFOHEADER is present.
        if pixel_offset >= 18 && self.length >= 18 {
            if let Some(dib_size) = self.read_u32_le(14)? {
                if dib_size >= 40 && self.length >= 26 {
                    let width = self.read_i32_le(18)?;
                    let height = self.read_i32_le(22)?;
                    if width.is_none_or(|w| w <= 0) || height.is_none_or(|h| h == 0) {
                        return Err(MediaUtilsError::InvalidImageStructure {
                            format: "bmp",
                            reason: "invalid DIB header dimensions",
                        });
                    }
                } else if dib_size == 12 && self.length >= 22 {
                    let width = self.read_u16_le(18)?;
                    let height = self.read_u16_le(20)?;
                    if width.is_none_or(|w| w == 0) || height.is_none_or(|h| h == 0) {
                        return Err(MediaUtilsError::InvalidImageStructure {
                            format: "bmp",
                            reason: "invalid OS/2 DIB header dimensions",
                        });
                    }
                }
            }
        }
        Ok(())
    }

    fn validate_iso_boxes(&mut self, format: ImageFormat) -> Result<(), MediaUtilsError> {
        let fmt = if format == ImageFormat::Avif {
            "avif"
        } else {
            "heif"
        };
        let mut offset = 0u64;
        let mut has_media = false;
        while offset.checked_add(8).is_some_and(|e| e <= self.length) {
            let Some(size) = self.read_u32_be(offset)? else {
                return Err(MediaUtilsError::InvalidImageStructure {
                    format: fmt,
                    reason: "truncated ISO BMFF box header",
                });
            };
            let header_size: u64 = if size == 1 { 16 } else { 8 };
            let total_size = match size {
                0 => self.length - offset,
                1 => {
                    if offset.checked_add(16).is_none_or(|e| e > self.length) {
                        return Err(MediaUtilsError::InvalidImageStructure {
                            format: fmt,
                            reason: "truncated 64-bit extended box size",
                        });
                    }
                    self.read_u64_be(offset + 8)?
                        .ok_or(MediaUtilsError::InvalidImageStructure {
                            format: fmt,
                            reason: "unreadable 64-bit extended box size",
                        })?
                }
                _ => size as u64,
            };
            if total_size < header_size || total_size > self.length.saturating_sub(offset) {
                return Err(MediaUtilsError::InvalidImageStructure {
                    format: fmt,
                    reason: "ISO BMFF box size out of bounds",
                });
            }
            let mut box_type = [0u8; 4];
            if !self.read_exact_at(offset + 4, &mut box_type)? {
                return Err(MediaUtilsError::InvalidImageStructure {
                    format: fmt,
                    reason: "truncated box type",
                });
            }
            if (&box_type == b"mdat" || &box_type == b"meta") && total_size > header_size {
                has_media = true;
            }
            offset = offset
                .checked_add(total_size)
                .ok_or(MediaUtilsError::InvalidImageStructure {
                    format: fmt,
                    reason: "ISO BMFF box offset overflow",
                })?;
        }
        if offset == self.length && has_media {
            Ok(())
        } else {
            Err(MediaUtilsError::InvalidImageStructure {
                format: fmt,
                reason: "incomplete ISO BMFF box sequence or missing mdat/meta box",
            })
        }
    }
}

fn gif_color_table_bytes(flags: u8) -> u64 {
    if (flags & 0x80) == 0 {
        0
    } else {
        3u64 << ((flags & 0x07) + 1)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;

    fn make_png_chunk(chunk_type: &[u8; 4], data: &[u8]) -> Vec<u8> {
        let mut out = Vec::with_capacity(data.len() + 12);
        out.extend_from_slice(&(data.len() as u32).to_be_bytes());
        out.extend_from_slice(chunk_type);
        out.extend_from_slice(data);
        let mut hasher = crc32fast::Hasher::new();
        hasher.update(chunk_type);
        hasher.update(data);
        out.extend_from_slice(&hasher.finalize().to_be_bytes());
        out
    }

    fn make_valid_png() -> Vec<u8> {
        let mut out = PNG_SIGNATURE.to_vec();
        let ihdr = [
            0, 0, 0, 1, // width 1
            0, 0, 0, 1, // height 1
            8, 2, 0, 0, 0,
        ];
        out.extend(make_png_chunk(b"IHDR", &ihdr));
        out.extend(make_png_chunk(b"IDAT", &[0x78, 0x9C, 0x63, 0x00, 0x00, 0x00, 0x02, 0x00, 0x01]));
        out.extend(make_png_chunk(b"IEND", &[]));
        out
    }

    fn make_valid_jpeg() -> Vec<u8> {
        let mut out = vec![0xFF, 0xD8];
        // APP0 segment with length 4 (2 length bytes + 2 payload bytes)
        out.extend_from_slice(&[0xFF, 0xE0, 0x00, 0x04, 0x01, 0x02]);
        // SOS segment with length 4
        out.extend_from_slice(&[0xFF, 0xDA, 0x00, 0x04, 0x00, 0x00]);
        // Scan data + EOI
        out.extend_from_slice(&[0x12, 0x34, 0x56, 0xFF, 0xD9]);
        out
    }

    fn make_valid_gif() -> Vec<u8> {
        let mut out = Vec::new();
        out.extend_from_slice(b"GIF89a");
        // Logical screen descriptor: 1x1, no GCT
        out.extend_from_slice(&[0x01, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00]);
        // Image descriptor (0x2C)
        out.push(0x2C);
        out.extend_from_slice(&[0, 0, 0, 0, 1, 0, 1, 0, 0]);
        // LZW min code size = 2, 1 sub-block of 2 bytes, terminator 0x00
        out.extend_from_slice(&[0x02, 0x02, 0x44, 0x01, 0x00]);
        // Trailer
        out.push(0x3B);
        out
    }

    fn make_valid_webp() -> Vec<u8> {
        let payload = [0u8; 5]; // odd length to exercise padding byte
        let riff_size = 4u32 + 8u32 + payload.len() as u32 + 1u32;
        let mut out = Vec::new();
        out.extend_from_slice(b"RIFF");
        out.extend_from_slice(&riff_size.to_le_bytes());
        out.extend_from_slice(b"WEBP");
        out.extend_from_slice(b"VP8X");
        out.extend_from_slice(&(payload.len() as u32).to_le_bytes());
        out.extend_from_slice(&payload);
        out.push(0x00); // padding byte
        out
    }

    fn make_valid_bmp() -> Vec<u8> {
        let pixel_bytes = [0x00u8, 0x00, 0xFF, 0x00];
        let pixel_offset = 54u32;
        let file_size = pixel_offset + pixel_bytes.len() as u32;
        let mut out = vec![0u8; 54];
        out[0..2].copy_from_slice(b"BM");
        out[2..6].copy_from_slice(&file_size.to_le_bytes());
        out[10..14].copy_from_slice(&pixel_offset.to_le_bytes());
        // BITMAPINFOHEADER (40 bytes)
        out[14..18].copy_from_slice(&40u32.to_le_bytes());
        out[18..22].copy_from_slice(&1i32.to_le_bytes()); // width = 1
        out[22..26].copy_from_slice(&1i32.to_le_bytes()); // height = 1
        out.extend_from_slice(&pixel_bytes);
        out
    }

    fn make_iso_box(box_type: &[u8; 4], payload: &[u8]) -> Vec<u8> {
        let total = (8 + payload.len()) as u32;
        let mut out = Vec::with_capacity(total as usize);
        out.extend_from_slice(&total.to_be_bytes());
        out.extend_from_slice(box_type);
        out.extend_from_slice(payload);
        out
    }

    fn make_valid_avif(brand: &[u8; 4], compat: &[u8; 4]) -> Vec<u8> {
        let mut ftyp_payload = Vec::new();
        ftyp_payload.extend_from_slice(brand);
        ftyp_payload.extend_from_slice(&0u32.to_be_bytes()); // minor version
        ftyp_payload.extend_from_slice(compat);
        let mut out = make_iso_box(b"ftyp", &ftyp_payload);
        out.extend(make_iso_box(b"meta", &[0, 0, 0, 0, 1, 2, 3, 4]));
        out.extend(make_iso_box(b"mdat", &[0xAA, 0xBB, 0xCC, 0xDD]));
        out
    }

    #[test]
    fn validates_all_supported_formats() {
        assert_eq!(validate_image_bytes(&make_valid_jpeg()).unwrap(), ImageFormat::Jpeg);
        assert_eq!(validate_image_bytes(&make_valid_png()).unwrap(), ImageFormat::Png);
        assert_eq!(validate_image_bytes(&make_valid_gif()).unwrap(), ImageFormat::Gif);
        assert_eq!(validate_image_bytes(&make_valid_webp()).unwrap(), ImageFormat::Webp);
        assert_eq!(validate_image_bytes(&make_valid_bmp()).unwrap(), ImageFormat::Bmp);
        assert_eq!(
            validate_image_bytes(&make_valid_avif(b"avif", b"mif1")).unwrap(),
            ImageFormat::Avif
        );
        // Priority: mif1 major with avif compatible -> Avif
        assert_eq!(
            validate_image_bytes(&make_valid_avif(b"mif1", b"avif")).unwrap(),
            ImageFormat::Avif
        );
        assert_eq!(
            validate_image_bytes(&make_valid_avif(b"heic", b"mif1")).unwrap(),
            ImageFormat::Heif
        );
        assert_eq!(
            validate_image_bytes(&make_valid_avif(b"mif1", b"heix")).unwrap(),
            ImageFormat::Heif
        );
    }

    #[test]
    fn jpeg_rejects_truncated_and_eoi_before_sos_and_accepts_trailing_zero_fill() {
        let mut with_fill = make_valid_jpeg();
        with_fill.extend_from_slice(&[0x00, 0x00, 0x00]);
        assert_eq!(validate_image_bytes(&with_fill).unwrap(), ImageFormat::Jpeg);

        let mut no_eoi = make_valid_jpeg();
        no_eoi.truncate(no_eoi.len() - 2);
        assert!(validate_image_bytes(&no_eoi).is_err());

        // EOI before SOS
        let eoi_early = [0xFF, 0xD8, 0xFF, 0xD9, 0xFF, 0xDA, 0x00, 0x02];
        assert!(validate_image_bytes(&eoi_early).is_err());

        // Boundary-straddling EOI across 4096-byte reverse scan chunk
        let mut straddle = vec![0xFF, 0xD8, 0xFF, 0xDA, 0x00, 0x02];
        straddle.extend(std::iter::repeat_n(0x42, CONTAINER_BUF_SIZE - 2));
        straddle.extend_from_slice(&[0xFF, 0xD9]);
        straddle.extend(std::iter::repeat_n(0x00, CONTAINER_BUF_SIZE - 1));
        assert_eq!(validate_image_bytes(&straddle).unwrap(), ImageFormat::Jpeg);
    }

    #[test]
    fn png_rejects_missing_idat_truncated_and_bad_iend_crc() {
        let mut bad_crc = make_valid_png();
        let len = bad_crc.len();
        bad_crc[len - 1] ^= 0xFF;
        assert!(validate_image_bytes(&bad_crc).is_err());

        let mut no_idat = PNG_SIGNATURE.to_vec();
        no_idat.extend(make_png_chunk(b"IHDR", &[0; 13]));
        no_idat.extend(make_png_chunk(b"IEND", &[]));
        assert!(validate_image_bytes(&no_idat).is_err());

        let mut truncated = make_valid_png();
        truncated.truncate(truncated.len() - 4);
        assert!(validate_image_bytes(&truncated).is_err());
    }

    #[test]
    fn gif_webp_bmp_reject_corruption() {
        let mut gif_no_trailer = make_valid_gif();
        gif_no_trailer.pop();
        assert!(validate_image_bytes(&gif_no_trailer).is_err());

        let mut webp_short = make_valid_webp();
        webp_short.pop();
        assert!(validate_image_bytes(&webp_short).is_err());

        let mut webp_bad_chunk = make_valid_webp();
        webp_bad_chunk[16..20].copy_from_slice(&999u32.to_le_bytes());
        assert!(validate_image_bytes(&webp_bad_chunk).is_err());

        let mut bmp_bad_size = make_valid_bmp();
        bmp_bad_size[2..6].copy_from_slice(&9999u32.to_le_bytes());
        assert!(validate_image_bytes(&bmp_bad_size).is_err());

        let mut bmp_zero_dim = make_valid_bmp();
        bmp_zero_dim[18..22].copy_from_slice(&0i32.to_le_bytes());
        assert!(validate_image_bytes(&bmp_zero_dim).is_err());
    }

    #[test]
    fn iso_bmff_handles_extended_size_and_size_zero_eof_and_rejects_overflow() {
        // Box with size == 0 extending to EOF
        let mut ftyp = Vec::new();
        ftyp.extend_from_slice(b"avif");
        ftyp.extend_from_slice(&0u32.to_be_bytes());
        ftyp.extend_from_slice(b"mif1");
        let mut with_eof_box = make_iso_box(b"ftyp", &ftyp);
        with_eof_box.extend_from_slice(&0u32.to_be_bytes());
        with_eof_box.extend_from_slice(b"mdat");
        with_eof_box.extend_from_slice(&[1, 2, 3, 4]);
        assert_eq!(validate_image_bytes(&with_eof_box).unwrap(), ImageFormat::Avif);

        // Box with size == 1 (64-bit extended size)
        let mut with_ext = make_iso_box(b"ftyp", &ftyp);
        with_ext.extend_from_slice(&1u32.to_be_bytes());
        with_ext.extend_from_slice(b"mdat");
        with_ext.extend_from_slice(&20u64.to_be_bytes()); // 16-byte header + 4 payload bytes
        with_ext.extend_from_slice(&[1, 2, 3, 4]);
        assert_eq!(validate_image_bytes(&with_ext).unwrap(), ImageFormat::Avif);

        // Malicious extended size overflow (u64::MAX)
        let mut overflow = make_iso_box(b"ftyp", &ftyp);
        overflow.extend_from_slice(&1u32.to_be_bytes());
        overflow.extend_from_slice(b"mdat");
        overflow.extend_from_slice(&u64::MAX.to_be_bytes());
        overflow.extend_from_slice(&[1, 2, 3, 4]);
        assert!(validate_image_bytes(&overflow).is_err());

        // Missing mdat/meta
        let only_ftyp = make_iso_box(b"ftyp", &ftyp);
        assert!(validate_image_bytes(&only_ftyp).is_err());
    }

    #[test]
    fn enforces_max_validated_image_bytes_and_file_helper() {
        let png = make_valid_png();
        let err = validate_image_bytes_with_limit(&png, (png.len() - 1) as u64).unwrap_err();
        assert!(matches!(err, MediaUtilsError::SizeLimitExceeded { .. }));
        assert!(matches!(validate_image_bytes(&[]), Err(MediaUtilsError::EmptyInput)));

        let tmp = std::env::temp_dir().join(format!(
            "raven_media_utils_img_{}.png",
            std::process::id()
        ));
        {
            let mut f = File::create(&tmp).unwrap();
            f.write_all(&png).unwrap();
        }
        assert_eq!(validate_image_file(&tmp).unwrap(), ImageFormat::Png);
        assert!(matches!(
            validate_image_file_with_limit(&tmp, 10),
            Err(MediaUtilsError::SizeLimitExceeded { .. })
        ));
        let _ = std::fs::remove_file(&tmp);
    }

    #[test]
    fn helper_math_matches_v1() {
        assert!(is_supported_image_name("001.JPG"));
        assert!(is_supported_image_name("cover.avif"));
        assert!(!is_supported_image_name("info.json"));
        assert_eq!(compute_in_sample_size(4000, 4000, 4_000_000), 2);
        assert_eq!(compute_in_sample_size(1000, 1000, 4_000_000), 1);
        assert_eq!(compute_thumbnail_sample_size(1600, 400), 4);
        assert_eq!(compute_thumbnail_edge(600, 1200, 300), 150);
    }
}
