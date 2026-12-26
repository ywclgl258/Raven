use std::io::Cursor;

use image::codecs::jpeg::JpegEncoder;
use image::codecs::png::PngEncoder;
use image::codecs::webp::WebPEncoder;
use image::{DynamicImage, ExtendedColorType, ImageEncoder, ImageReader, Limits, RgbaImage};
use md5::{Digest, Md5};
use serde::{Deserialize, Serialize};

use crate::error::MediaUtilsError;

/// Default JMComic `scramble_id` baseline observed in v1 fixtures.
pub const DEFAULT_SCRAMBLE_ID: i64 = 220_980;

/// Chapters strictly below this ID (and `>= scramble_id`) use a fixed 10 strips.
pub const LEGACY_FIXED_TEN_THRESHOLD: i64 = 268_850;

/// Chapters `>= 421_926` use modulo 8 (`{2..=16}`); earlier MD5 chapters use modulo 10 (`{2..=20}`).
pub const MOD_EIGHT_THRESHOLD: i64 = 421_926;

/// Minimum non-zero strip count produced by JMComic unscrambling.
pub const MIN_STRIPS: u32 = 2;

/// Maximum strip count produced by JMComic unscrambling.
pub const MAX_STRIPS: u32 = 20;

/// Maximum decoded pixel budget (12 MP) before rejecting full-image unscramble decode.
pub const MAX_UNSCRAMBLE_PIXELS: u64 = 12_000_000;

/// Default JPEG encode quality matching v1 `JmcomicBitmapUnscrambler`.
pub const DEFAULT_JPEG_QUALITY: u8 = 92;

const HEX_DIGITS: &[u8; 16] = b"0123456789abcdef";

/// Describes one horizontal strip copy from a scrambled image to its restored position.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct StripSlice {
    pub source_top: u32,
    pub destination_top: u32,
    pub height: u32,
}

/// Target encoding format for re-encoded unscrambled images.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum OutputImageFormat {
    Png,
    Jpeg,
    Webp,
}

/// Computes the JMComic strip count using [`DEFAULT_SCRAMBLE_ID`].
pub fn compute_strip_count(chapter_id: i64, filename_stem: &str) -> u32 {
    compute_strip_count_with_scramble_id(chapter_id, DEFAULT_SCRAMBLE_ID, filename_stem)
}

/// Computes the JMComic strip count with an explicit `scramble_id` (1:1 parity with v1 `JmcomicStripMath`).
///
/// Rules:
/// - `chapter_id < scramble_id` -> `0` (unscrambled)
/// - `chapter_id < 268_850` -> `10`
/// - Otherwise `MD5("{chapter_id}{filename_stem}")`: take lowest hex digit's ASCII byte `last_hex`:
///   - `chapter_id < 421_926` -> `((last_hex % 10) * 2) + 2` (in `{2, 4, ..., 20}`)
///   - `chapter_id >= 421_926` -> `((last_hex % 8) * 2) + 2` (in `{2, 4, ..., 16}`)
pub fn compute_strip_count_with_scramble_id(
    chapter_id: i64,
    scramble_id: i64,
    filename_stem: &str,
) -> u32 {
    if chapter_id < scramble_id {
        return 0;
    }
    if chapter_id < LEGACY_FIXED_TEN_THRESHOLD {
        return 10;
    }
    let mut hasher = Md5::new();
    hasher.update(chapter_id.to_string().as_bytes());
    hasher.update(filename_stem.as_bytes());
    let digest = hasher.finalize();
    let last_byte = digest[digest.len() - 1];
    let last_hex = HEX_DIGITS[(last_byte & 0x0F) as usize];
    let modulus = if chapter_id < MOD_EIGHT_THRESHOLD {
        10u8
    } else {
        8u8
    };
    u32::from(last_hex % modulus) * 2 + 2
}

/// Plans horizontal strip reassembly slices matching v1 `JmcomicStripMath.computeSlicePlan`.
///
/// Remainder pixels are attached to `index == 0` (bottom of source -> top of destination).
pub fn plan_strip_slices(
    width: u32,
    height: u32,
    strip_count: u32,
) -> Result<Vec<StripSlice>, MediaUtilsError> {
    if width == 0 || height == 0 {
        return Err(MediaUtilsError::InvalidInput(format!(
            "image dimensions must be positive: {width}x{height}"
        )));
    }
    if strip_count == 0 {
        return Ok(vec![StripSlice {
            source_top: 0,
            destination_top: 0,
            height,
        }]);
    }
    let max_allowed = height.min(MAX_STRIPS);
    if strip_count < MIN_STRIPS || strip_count > max_allowed {
        return Err(MediaUtilsError::InvalidStripCount {
            strip_count,
            height,
        });
    }
    let strip_height = height / strip_count;
    let remainder = height % strip_count;
    let mut destination_top = 0u32;
    let mut slices = Vec::with_capacity(strip_count as usize);

    for index in 0..strip_count {
        let source_top = height - (index + 1) * strip_height - remainder;
        let slice_height = strip_height + if index == 0 { remainder } else { 0 };
        slices.push(StripSlice {
            source_top,
            destination_top,
            height: slice_height,
        });
        destination_top += slice_height;
    }
    Ok(slices)
}

/// Unscrambles a decoded RGBA image using the JMComic strip geometry plan.
pub fn unscramble_rgba(src: &RgbaImage, strip_count: u32) -> Result<RgbaImage, MediaUtilsError> {
    let (width, height) = src.dimensions();
    if strip_count == 0 {
        return Ok(src.clone());
    }
    let slices = plan_strip_slices(width, height, strip_count)?;
    let row_bytes = (width as usize)
        .checked_mul(4)
        .ok_or_else(|| MediaUtilsError::InvalidInput("row stride overflow".to_owned()))?;
    let src_raw = src.as_raw();
    let mut dst_raw = vec![0u8; src_raw.len()];

    for slice in slices {
        let copy_len = (slice.height as usize)
            .checked_mul(row_bytes)
            .ok_or_else(|| MediaUtilsError::InvalidInput("slice byte size overflow".to_owned()))?;
        let src_start = (slice.source_top as usize) * row_bytes;
        let dst_start = (slice.destination_top as usize) * row_bytes;
        let src_slice = src_raw
            .get(src_start..src_start + copy_len)
            .ok_or_else(|| MediaUtilsError::InvalidInput("source slice out of bounds".to_owned()))?;
        let dst_slice = dst_raw
            .get_mut(dst_start..dst_start + copy_len)
            .ok_or_else(|| {
                MediaUtilsError::InvalidInput("destination slice out of bounds".to_owned())
            })?;
        dst_slice.copy_from_slice(src_slice);
    }

    RgbaImage::from_raw(width, height, dst_raw)
        .ok_or_else(|| MediaUtilsError::InvalidInput("failed to construct output RGBA image".to_owned()))
}

/// Inverse of [`unscramble_rgba`]: scrambles an original RGBA image according to `strip_count`.
pub fn scramble_rgba(original: &RgbaImage, strip_count: u32) -> Result<RgbaImage, MediaUtilsError> {
    let (width, height) = original.dimensions();
    if strip_count == 0 {
        return Ok(original.clone());
    }
    let slices = plan_strip_slices(width, height, strip_count)?;
    let row_bytes = (width as usize)
        .checked_mul(4)
        .ok_or_else(|| MediaUtilsError::InvalidInput("row stride overflow".to_owned()))?;
    let orig_raw = original.as_raw();
    let mut scrambled_raw = vec![0u8; orig_raw.len()];

    for slice in slices {
        let copy_len = (slice.height as usize)
            .checked_mul(row_bytes)
            .ok_or_else(|| MediaUtilsError::InvalidInput("slice byte size overflow".to_owned()))?;
        let orig_start = (slice.destination_top as usize) * row_bytes;
        let dst_start = (slice.source_top as usize) * row_bytes;
        let src_slice = orig_raw
            .get(orig_start..orig_start + copy_len)
            .ok_or_else(|| MediaUtilsError::InvalidInput("source slice out of bounds".to_owned()))?;
        let dst_slice = scrambled_raw
            .get_mut(dst_start..dst_start + copy_len)
            .ok_or_else(|| {
                MediaUtilsError::InvalidInput("destination slice out of bounds".to_owned())
            })?;
        dst_slice.copy_from_slice(src_slice);
    }

    RgbaImage::from_raw(width, height, scrambled_raw)
        .ok_or_else(|| MediaUtilsError::InvalidInput("failed to construct scrambled RGBA image".to_owned()))
}

/// Unscrambles encoded image bytes using [`DEFAULT_SCRAMBLE_ID`] and re-encodes as `output_format`.
///
/// Enforces [`MAX_UNSCRAMBLE_PIXELS`] strictly via header dimensions before full pixel decoding.
pub fn unscramble_image(
    encoded_bytes: &[u8],
    chapter_id: i64,
    filename_stem: &str,
    output_format: OutputImageFormat,
) -> Result<Vec<u8>, MediaUtilsError> {
    unscramble_image_with_scramble_id(
        encoded_bytes,
        chapter_id,
        DEFAULT_SCRAMBLE_ID,
        filename_stem,
        output_format,
    )
}

/// Unscrambles encoded image bytes with an explicit `scramble_id`.
pub fn unscramble_image_with_scramble_id(
    encoded_bytes: &[u8],
    chapter_id: i64,
    scramble_id: i64,
    filename_stem: &str,
    output_format: OutputImageFormat,
) -> Result<Vec<u8>, MediaUtilsError> {
    let strip_count = compute_strip_count_with_scramble_id(chapter_id, scramble_id, filename_stem);
    unscramble_image_with_strips(encoded_bytes, strip_count, output_format)
}

/// Unscrambles encoded image bytes for a precomputed `strip_count`.
/// Returns `encoded_bytes.to_vec()` unchanged when `strip_count == 0`.
pub fn unscramble_image_with_strips(
    encoded_bytes: &[u8],
    strip_count: u32,
    output_format: OutputImageFormat,
) -> Result<Vec<u8>, MediaUtilsError> {
    if encoded_bytes.is_empty() {
        return Err(MediaUtilsError::EmptyInput);
    }
    if strip_count == 0 {
        return Ok(encoded_bytes.to_vec());
    }

    // Header-only dimension check BEFORE allocating any pixel buffer.
    let (width, height) = read_dimensions_checked(encoded_bytes, MAX_UNSCRAMBLE_PIXELS)?;

    // Validate strip plan against actual image height before decoding pixels.
    let _ = plan_strip_slices(width, height, strip_count)?;

    let mut reader = ImageReader::new(Cursor::new(encoded_bytes))
        .with_guessed_format()
        .map_err(|e| MediaUtilsError::ImageDecode(e.to_string()))?;
    let mut limits = Limits::default();
    limits.max_image_width = Some(width);
    limits.max_image_height = Some(height);
    reader.limits(limits);

    let decoded = reader
        .decode()
        .map_err(|e| MediaUtilsError::ImageDecode(e.to_string()))?
        .to_rgba8();

    let restored = unscramble_rgba(&decoded, strip_count)?;
    encode_rgba(&restored, output_format)
}

/// Reads image dimensions from headers and enforces `max_pixels` without full decode.
pub fn read_dimensions_checked(
    encoded_bytes: &[u8],
    max_pixels: u64,
) -> Result<(u32, u32), MediaUtilsError> {
    let reader = ImageReader::new(Cursor::new(encoded_bytes))
        .with_guessed_format()
        .map_err(|e| MediaUtilsError::ImageDecode(e.to_string()))?;
    let (width, height) = reader
        .into_dimensions()
        .map_err(|e| MediaUtilsError::ImageDecode(e.to_string()))?;
    if width == 0 || height == 0 {
        return Err(MediaUtilsError::InvalidInput(format!(
            "image dimensions must be positive: {width}x{height}"
        )));
    }
    let pixels = (width as u64).saturating_mul(height as u64);
    if pixels > max_pixels {
        return Err(MediaUtilsError::PixelBudgetExceeded {
            width,
            height,
            pixels,
            limit: max_pixels,
        });
    }
    Ok((width, height))
}

fn encode_rgba(image: &RgbaImage, format: OutputImageFormat) -> Result<Vec<u8>, MediaUtilsError> {
    let mut out = Vec::new();
    match format {
        OutputImageFormat::Png => {
            let encoder = PngEncoder::new(&mut out);
            encoder
                .write_image(
                    image.as_raw(),
                    image.width(),
                    image.height(),
                    ExtendedColorType::Rgba8,
                )
                .map_err(|e| MediaUtilsError::ImageEncode(e.to_string()))?;
        }
        OutputImageFormat::Jpeg => {
            let rgb = DynamicImage::ImageRgba8(image.clone()).to_rgb8();
            let mut encoder = JpegEncoder::new_with_quality(&mut out, DEFAULT_JPEG_QUALITY);
            encoder
                .encode_image(&rgb)
                .map_err(|e| MediaUtilsError::ImageEncode(e.to_string()))?;
        }
        OutputImageFormat::Webp => {
            let encoder = WebPEncoder::new_lossless(&mut out);
            encoder
                .write_image(
                    image.as_raw(),
                    image.width(),
                    image.height(),
                    ExtendedColorType::Rgba8,
                )
                .map_err(|e| MediaUtilsError::ImageEncode(e.to_string()))?;
        }
    }
    Ok(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use image::Rgba;

    #[test]
    fn strip_count_matches_v1_threshold_rules() {
        // Below scramble_id -> 0
        assert_eq!(
            compute_strip_count_with_scramble_id(200_000, 220_980, "00001"),
            0
        );
        assert_eq!(compute_strip_count(200_000, "00001"), 0);

        // At scramble_id and strictly below 268_850 -> fixed 10
        assert_eq!(
            compute_strip_count_with_scramble_id(220_980, 220_980, "00001"),
            10
        );
        assert_eq!(compute_strip_count(250_000, "00001"), 10);
        assert_eq!(compute_strip_count(268_849, "00001"), 10);

        // Between 268_850 and 421_926 -> even in 2..=20
        for cid in [268_850, 350_000, 421_925] {
            let n = compute_strip_count(cid, "00001");
            assert!((2..=20).contains(&n) && n.is_multiple_of(2), "cid={cid}, got {n}");
        }

        // >= 421_926 -> even in 2..=16
        for cid in [421_926, 500_000, 999_999] {
            let n = compute_strip_count(cid, "00001");
            assert!((2..=16).contains(&n) && n.is_multiple_of(2), "cid={cid}, got {n}");
        }

        // Cross-check exact MD5 formula for known input ("35000000001" and "50000000001")
        for (cid, modulus) in [(350_000i64, 10u8), (500_000i64, 8u8)] {
            let digest = Md5::digest(format!("{cid}00001").as_bytes());
            let last_hex = HEX_DIGITS[(digest[15] & 0x0F) as usize];
            let expected = u32::from(last_hex % modulus) * 2 + 2;
            assert_eq!(compute_strip_count(cid, "00001"), expected);
        }
    }

    #[test]
    fn slice_plan_matches_v1_geometry_vector() {
        let slices = plan_strip_slices(100, 103, 4).unwrap();
        assert_eq!(
            slices,
            vec![
                StripSlice {
                    source_top: 75,
                    destination_top: 0,
                    height: 28
                },
                StripSlice {
                    source_top: 50,
                    destination_top: 28,
                    height: 25
                },
                StripSlice {
                    source_top: 25,
                    destination_top: 53,
                    height: 25
                },
                StripSlice {
                    source_top: 0,
                    destination_top: 78,
                    height: 25
                },
            ]
        );
        assert_eq!(slices.iter().map(|s| s.height).sum::<u32>(), 103);

        // strip_count == 0 keeps original geometry
        assert_eq!(
            plan_strip_slices(50, 100, 0).unwrap(),
            vec![StripSlice {
                source_top: 0,
                destination_top: 0,
                height: 100
            }]
        );

        // Invalid dimensions / strip counts
        assert!(plan_strip_slices(10, 0, 4).is_err());
        assert!(plan_strip_slices(10, 100, 1).is_err());
        assert!(plan_strip_slices(10, 100, 22).is_err());
    }

    #[test]
    fn pixel_roundtrip_scramble_and_unscramble_all_formats() {
        let width = 16u32;
        let height = 103u32;
        let mut original = RgbaImage::new(width, height);
        for y in 0..height {
            for x in 0..width {
                original.put_pixel(
                    x,
                    y,
                    Rgba([(y * 2) as u8, (x * 15) as u8, ((x + y) % 256) as u8, 255]),
                );
            }
        }

        let strip_count = compute_strip_count(250_000, "00001");
        assert_eq!(strip_count, 10);

        let scrambled = scramble_rgba(&original, strip_count).unwrap();
        assert_ne!(scrambled.as_raw(), original.as_raw());

        // Exact RGBA roundtrip
        let restored_rgba = unscramble_rgba(&scrambled, strip_count).unwrap();
        assert_eq!(restored_rgba.as_raw(), original.as_raw());

        // Encode scrambled as PNG and roundtrip through unscramble_image for PNG / JPEG / WebP
        let scrambled_png = encode_rgba(&scrambled, OutputImageFormat::Png).unwrap();

        let out_png =
            unscramble_image(&scrambled_png, 250_000, "00001", OutputImageFormat::Png).unwrap();
        let decoded_png = ImageReader::new(Cursor::new(&out_png))
            .with_guessed_format()
            .unwrap()
            .decode()
            .unwrap()
            .to_rgba8();
        assert_eq!(decoded_png.as_raw(), original.as_raw());

        let out_webp =
            unscramble_image(&scrambled_png, 250_000, "00001", OutputImageFormat::Webp).unwrap();
        let decoded_webp = ImageReader::new(Cursor::new(&out_webp))
            .with_guessed_format()
            .unwrap()
            .decode()
            .unwrap()
            .to_rgba8();
        assert_eq!(decoded_webp.as_raw(), original.as_raw());

        let out_jpeg =
            unscramble_image(&scrambled_png, 250_000, "00001", OutputImageFormat::Jpeg).unwrap();
        assert_eq!(&out_jpeg[0..2], &[0xFF, 0xD8]);
        let decoded_jpeg = ImageReader::new(Cursor::new(&out_jpeg))
            .with_guessed_format()
            .unwrap()
            .decode()
            .unwrap();
        assert_eq!(decoded_jpeg.width(), width);
        assert_eq!(decoded_jpeg.height(), height);

        // Unscrambled chapter returns bytes untouched
        let untouched =
            unscramble_image(&scrambled_png, 100_000, "00001", OutputImageFormat::Png).unwrap();
        assert_eq!(untouched, scrambled_png);
    }

    #[test]
    fn rejects_pixel_budget_bomb_from_png_header_without_decoding() {
        // Craft a minimal PNG header claiming 4000 x 4000 = 16,000,000 pixels (> 12 MP).
        let mut bomb = vec![0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A];
        let mut ihdr = Vec::new();
        ihdr.extend_from_slice(&4000u32.to_be_bytes());
        ihdr.extend_from_slice(&4000u32.to_be_bytes());
        ihdr.extend_from_slice(&[8, 2, 0, 0, 0]);
        bomb.extend_from_slice(&(ihdr.len() as u32).to_be_bytes());
        bomb.extend_from_slice(b"IHDR");
        bomb.extend_from_slice(&ihdr);
        let mut hasher = crc32fast::Hasher::new();
        hasher.update(b"IHDR");
        hasher.update(&ihdr);
        bomb.extend_from_slice(&hasher.finalize().to_be_bytes());

        // `png 0.18`'s `read_info()` scans until the first IDAT chunk before returning dimensions.
        let idat_data: &[u8] = &[];
        bomb.extend_from_slice(&(idat_data.len() as u32).to_be_bytes());
        bomb.extend_from_slice(b"IDAT");
        let mut idat_crc = crc32fast::Hasher::new();
        idat_crc.update(b"IDAT");
        bomb.extend_from_slice(&idat_crc.finalize().to_be_bytes());

        bomb.extend_from_slice(&0u32.to_be_bytes());
        bomb.extend_from_slice(b"IEND");
        bomb.extend_from_slice(&0xAE42_6082u32.to_be_bytes());

        let err = unscramble_image_with_strips(&bomb, 4, OutputImageFormat::Png).unwrap_err();
        assert!(matches!(
            err,
            MediaUtilsError::PixelBudgetExceeded {
                width: 4000,
                height: 4000,
                pixels: 16_000_000,
                limit: MAX_UNSCRAMBLE_PIXELS
            }
        ));
    }
}
