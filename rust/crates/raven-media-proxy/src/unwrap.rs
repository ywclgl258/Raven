use bytes::Bytes;

use crate::error::ProxyError;

/// Default maximum probe/buffer threshold matching v1 `UnwrappingMediaDataSource` (8 MiB).
pub const DEFAULT_BUFFER_PROBE_MAX_BYTES: usize = 8 * 1024 * 1024;

/// Hard upper bound while buffering wrapped media payloads (64 MiB), matching v1
/// `UnwrappingMediaDataSource` and `RouPngProtocol.MAX_UNWRAPPED_BYTES`.
pub const WRAPPED_RESPONSE_HARD_LIMIT_BYTES: usize = 64 * 1024 * 1024;

/// Standard 8-byte PNG file signature.
pub const PNG_SIGNATURE: &[u8; 8] = b"\x89PNG\r\n\x1a\n";

/// Uncompressed/custom `roUd` chunk type (`0x726f5564`) used by v1 `RouPngProtocol`.
pub const PNG_CHUNK_ROUD: &[u8; 4] = b"roUd";

/// Standard PNG terminator chunk type.
pub const PNG_CHUNK_IEND: &[u8; 4] = b"IEND";

/// Flag bit inside a `roUd` chunk indicating zlib-deflated payload.
pub const ROUD_FLAG_DEFLATED: u8 = 0x01;

/// Output of [`MediaTransportUnwrapper::unwrap_payload`].
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct UnwrapResult {
    pub payload: Bytes,
    pub content_type: Option<String>,
}

/// Strategy hook for unwrapping obfuscated/container-wrapped media responses.
///
/// Mirrors v1 `MediaTransportHook` + `UnwrappingMediaDataSource`.
pub trait MediaTransportUnwrapper: Send + Sync {
    /// Number of leading response bytes needed to decide whether to buffer and unwrap.
    fn probe_bytes(&self) -> usize;

    /// Returns `true` when the response must be buffered in full before unwrapping.
    fn should_buffer_response(&self, prefix: &[u8], content_length: Option<u64>) -> bool;

    /// Unwraps the fully buffered response payload.
    fn unwrap_payload(&self, full_bytes: &[u8]) -> Result<UnwrapResult, ProxyError>;

    /// Maximum bytes allowed to be buffered while unwrapping.
    fn max_buffered_bytes(&self) -> usize {
        WRAPPED_RESPONSE_HARD_LIMIT_BYTES
    }
}

/// No-op unwrapper that always streams responses through unmodified.
#[derive(Debug, Default, Clone, Copy)]
pub struct PassthroughUnwrapper;

impl MediaTransportUnwrapper for PassthroughUnwrapper {
    fn probe_bytes(&self) -> usize {
        0
    }

    fn should_buffer_response(&self, _prefix: &[u8], _content_length: Option<u64>) -> bool {
        false
    }

    fn unwrap_payload(&self, full_bytes: &[u8]) -> Result<UnwrapResult, ProxyError> {
        Ok(UnwrapResult {
            payload: Bytes::copy_from_slice(full_bytes),
            content_type: None,
        })
    }
}

/// Unwraps media payloads disguised inside a PNG container.
///
/// Supports:
/// 1. Trailing embedded media payload appended immediately after the PNG `IEND` chunk.
/// 2. Uncompressed `roUd` chunk (`flag & 0x01 == 0`) matching v1 `RouPngProtocol`.
///
/// Deflated `roUd` chunks (`flag & 0x01 != 0`) return [`ProxyError::Unwrap`] because
/// `flate2` is not currently a dependency of `raven-media-proxy`.
#[derive(Debug, Clone)]
pub struct PngHeaderUnwrapper {
    default_content_type: Option<String>,
    max_buffered_bytes: usize,
}

impl Default for PngHeaderUnwrapper {
    fn default() -> Self {
        Self::new()
    }
}

impl PngHeaderUnwrapper {
    pub fn new() -> Self {
        Self {
            default_content_type: None,
            max_buffered_bytes: WRAPPED_RESPONSE_HARD_LIMIT_BYTES,
        }
    }

    pub fn with_content_type(content_type: impl Into<String>) -> Self {
        Self {
            default_content_type: Some(content_type.into()),
            max_buffered_bytes: WRAPPED_RESPONSE_HARD_LIMIT_BYTES,
        }
    }

    pub fn with_limits(default_content_type: Option<String>, max_buffered_bytes: usize) -> Self {
        Self {
            default_content_type,
            max_buffered_bytes,
        }
    }
}

impl MediaTransportUnwrapper for PngHeaderUnwrapper {
    fn probe_bytes(&self) -> usize {
        PNG_SIGNATURE.len()
    }

    fn should_buffer_response(&self, prefix: &[u8], _content_length: Option<u64>) -> bool {
        prefix.len() >= PNG_SIGNATURE.len() && &prefix[..PNG_SIGNATURE.len()] == PNG_SIGNATURE
    }

    fn max_buffered_bytes(&self) -> usize {
        self.max_buffered_bytes
    }

    fn unwrap_payload(&self, full_bytes: &[u8]) -> Result<UnwrapResult, ProxyError> {
        if full_bytes.len() > self.max_buffered_bytes {
            return Err(ProxyError::PayloadTooLarge {
                limit: self.max_buffered_bytes,
            });
        }
        if full_bytes.len() < PNG_SIGNATURE.len()
            || &full_bytes[..PNG_SIGNATURE.len()] != PNG_SIGNATURE
        {
            return Err(ProxyError::Unwrap(
                "Response does not begin with a valid PNG signature".to_owned(),
            ));
        }

        let mut offset = PNG_SIGNATURE.len();
        while let Some(header_end) = offset.checked_add(8) {
            if header_end > full_bytes.len() {
                break;
            }
            let length = u32::from_be_bytes([
                full_bytes[offset],
                full_bytes[offset + 1],
                full_bytes[offset + 2],
                full_bytes[offset + 3],
            ]) as usize;
            let chunk_type = [
                full_bytes[offset + 4],
                full_bytes[offset + 5],
                full_bytes[offset + 6],
                full_bytes[offset + 7],
            ];
            let data_start = header_end;
            let Some(data_end) = data_start.checked_add(length) else {
                return Err(ProxyError::Unwrap("PNG chunk length overflow".to_owned()));
            };
            let Some(chunk_end) = data_end.checked_add(4) else {
                return Err(ProxyError::Unwrap("PNG chunk CRC overflow".to_owned()));
            };
            if chunk_end > full_bytes.len() {
                return Err(ProxyError::Unwrap(
                    "Truncated PNG chunk in wrapped response".to_owned(),
                ));
            }

            if &chunk_type == PNG_CHUNK_ROUD && length > 1 {
                let flag = full_bytes[data_start];
                let raw = &full_bytes[data_start + 1..data_end];
                let owned_payload;
                let payload: &[u8] = if flag & ROUD_FLAG_DEFLATED != 0 {
                    use std::io::Read;
                    let decoder = flate2::read::ZlibDecoder::new(raw);
                    let mut inflated = Vec::new();
                    let limit = (self.max_buffered_bytes as u64).saturating_add(1);
                    decoder
                        .take(limit)
                        .read_to_end(&mut inflated)
                        .map_err(|err| {
                            ProxyError::Unwrap(format!("Failed to inflate PNG roUd chunk: {err}"))
                        })?;
                    if inflated.len() > self.max_buffered_bytes {
                        return Err(ProxyError::PayloadTooLarge {
                            limit: self.max_buffered_bytes,
                        });
                    }
                    owned_payload = inflated;
                    &owned_payload
                } else {
                    raw
                };
                let content_type =
                    detect_media_content_type(payload).or_else(|| self.default_content_type.clone());
                return Ok(UnwrapResult {
                    payload: Bytes::copy_from_slice(payload),
                    content_type,
                });
            }

            if &chunk_type == PNG_CHUNK_IEND {
                let trailing = &full_bytes[chunk_end..];
                if trailing.is_empty() {
                    return Err(ProxyError::Unwrap(
                        "PNG container has no embedded payload after IEND".to_owned(),
                    ));
                }
                if trailing.len() > self.max_buffered_bytes {
                    return Err(ProxyError::PayloadTooLarge {
                        limit: self.max_buffered_bytes,
                    });
                }
                let content_type = detect_media_content_type(trailing)
                    .or_else(|| self.default_content_type.clone());
                return Ok(UnwrapResult {
                    payload: Bytes::copy_from_slice(trailing),
                    content_type,
                });
            }

            offset = chunk_end;
        }

        Err(ProxyError::Unwrap(
            "Incomplete PNG container: missing IEND chunk".to_owned(),
        ))
    }
}

/// Checks whether adding `chunk_len` bytes to `current_len` stays within `limit`.
pub fn check_buffer_limit(
    current_len: usize,
    chunk_len: usize,
    limit: usize,
) -> Result<usize, ProxyError> {
    match current_len.checked_add(chunk_len) {
        Some(total) if total <= limit => Ok(total),
        _ => Err(ProxyError::PayloadTooLarge { limit }),
    }
}

/// Sniffs common media container signatures after unwrapping (matching v1 `RouPngProtocol`).
pub fn detect_media_content_type(payload: &[u8]) -> Option<String> {
    let trimmed = if payload.starts_with(&[0xEF, 0xBB, 0xBF]) {
        &payload[3..]
    } else {
        payload
    };
    if trimmed.starts_with(b"#EXTM3U") {
        return Some("application/vnd.apple.mpegurl".to_owned());
    }
    if payload.len() >= 188 && payload[0] == 0x47 && (payload.len() < 189 || payload[188] == 0x47)
    {
        return Some("video/mp2t".to_owned());
    }
    if payload.len() >= 8 && &payload[4..8] == b"ftyp" {
        return Some("video/mp4".to_owned());
    }
    if payload.starts_with(&[0x1A, 0x45, 0xDF, 0xA3]) {
        return Some("video/webm".to_owned());
    }
    None
}

/// Inclusive HTTP byte range (`start..=end`).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ByteRange {
    pub start: u64,
    pub end: u64,
}

impl ByteRange {
    /// Number of bytes covered by this inclusive range.
    pub fn len(&self) -> u64 {
        self.end.saturating_sub(self.start).saturating_add(1)
    }

    pub fn is_empty(&self) -> bool {
        self.len() == 0
    }

    /// Formats the HTTP `Content-Range` header value for a resource of `total_len` bytes.
    pub fn content_range_header(&self, total_len: u64) -> String {
        format!("bytes {}-{}/{total_len}", self.start, self.end)
    }
}

/// Parses a single HTTP `Range: bytes=...` header value against `total_len`.
///
/// Supports `bytes=start-end`, `bytes=start-`, and `bytes=-suffix`.
/// Multi-range, malformed, or out-of-bounds values return [`ProxyError::InvalidRange`].
pub fn parse_single_byte_range(header_value: &str, total_len: u64) -> Result<ByteRange, ProxyError> {
    if total_len == 0 {
        return Err(ProxyError::InvalidRange(
            "Cannot satisfy range on empty resource".to_owned(),
        ));
    }

    let trimmed = header_value.trim();
    if trimmed.len() < 6 || !trimmed[..6].eq_ignore_ascii_case("bytes=") {
        return Err(ProxyError::InvalidRange(
            "Range header must use bytes unit".to_owned(),
        ));
    }

    let spec = trimmed[6..].trim();
    if spec.contains(',') {
        return Err(ProxyError::InvalidRange(
            "Multi-range requests are not supported".to_owned(),
        ));
    }

    let Some((raw_start, raw_end)) = spec.split_once('-') else {
        return Err(ProxyError::InvalidRange(
            "Range header missing hyphen separator".to_owned(),
        ));
    };

    let raw_start = raw_start.trim();
    let raw_end = raw_end.trim();

    match (raw_start.is_empty(), raw_end.is_empty()) {
        (true, true) => Err(ProxyError::InvalidRange("Empty byte range".to_owned())),
        (false, false) => {
            let start = raw_start
                .parse::<u64>()
                .map_err(|_| ProxyError::InvalidRange("Invalid range start".to_owned()))?;
            let end = raw_end
                .parse::<u64>()
                .map_err(|_| ProxyError::InvalidRange("Invalid range end".to_owned()))?;
            if start > end || start >= total_len {
                return Err(ProxyError::InvalidRange(
                    "Requested byte range is out of bounds".to_owned(),
                ));
            }
            Ok(ByteRange {
                start,
                end: end.min(total_len - 1),
            })
        }
        (false, true) => {
            let start = raw_start
                .parse::<u64>()
                .map_err(|_| ProxyError::InvalidRange("Invalid range start".to_owned()))?;
            if start >= total_len {
                return Err(ProxyError::InvalidRange(
                    "Requested range start exceeds resource length".to_owned(),
                ));
            }
            Ok(ByteRange {
                start,
                end: total_len - 1,
            })
        }
        (true, false) => {
            let suffix = raw_end
                .parse::<u64>()
                .map_err(|_| ProxyError::InvalidRange("Invalid suffix length".to_owned()))?;
            if suffix == 0 {
                return Err(ProxyError::InvalidRange(
                    "Suffix byte length must be positive".to_owned(),
                ));
            }
            Ok(ByteRange {
                start: total_len.saturating_sub(suffix),
                end: total_len - 1,
            })
        }
    }
}

/// Zero-copy slice of `data` according to an already validated [`ByteRange`].
pub fn slice_byte_range(data: &Bytes, range: ByteRange) -> Result<Bytes, ProxyError> {
    let start = usize::try_from(range.start)
        .map_err(|_| ProxyError::InvalidRange("Range start overflows usize".to_owned()))?;
    let end = usize::try_from(range.end)
        .map_err(|_| ProxyError::InvalidRange("Range end overflows usize".to_owned()))?;
    if start > end || end >= data.len() {
        return Err(ProxyError::InvalidRange(
            "Requested range exceeds buffered payload bounds".to_owned(),
        ));
    }
    Ok(data.slice(start..=end))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn build_minimal_png(roud: Option<&[u8]>, trailing: &[u8]) -> Vec<u8> {
        let mut out = Vec::new();
        out.extend_from_slice(PNG_SIGNATURE);
        // Minimal 1x1 IHDR chunk
        let ihdr = [0, 0, 0, 1, 0, 0, 0, 1, 8, 2, 0, 0, 0];
        push_chunk(&mut out, b"IHDR", &ihdr);
        if let Some(data) = roud {
            push_chunk(&mut out, PNG_CHUNK_ROUD, data);
        }
        push_chunk(&mut out, PNG_CHUNK_IEND, &[]);
        out.extend_from_slice(trailing);
        out
    }

    fn push_chunk(out: &mut Vec<u8>, chunk_type: &[u8; 4], data: &[u8]) {
        out.extend_from_slice(&(data.len() as u32).to_be_bytes());
        out.extend_from_slice(chunk_type);
        out.extend_from_slice(data);
        out.extend_from_slice(&0u32.to_be_bytes()); // CRC skipped by unwrapper
    }

    #[test]
    fn unwraps_trailing_payload_after_iend_and_sniffs_mp4() {
        let mp4 = b"\x00\x00\x00\x18ftypisom\x00\x00\x02\x00isomiso2";
        let wrapped = build_minimal_png(None, mp4);
        let unwrapper = PngHeaderUnwrapper::new();
        assert!(unwrapper.should_buffer_response(&wrapped[..8], None));
        assert!(!unwrapper.should_buffer_response(b"not-png!", None));

        let unwrapped = unwrapper.unwrap_payload(&wrapped).unwrap();
        assert_eq!(unwrapped.payload.as_ref(), mp4);
        assert_eq!(unwrapped.content_type.as_deref(), Some("video/mp4"));
    }

    #[test]
    fn unwraps_plain_and_deflated_roud_chunks_with_budget() {
        use std::io::Write;

        let mut ts = vec![0x11u8; 376];
        ts[0] = 0x47;
        ts[188] = 0x47;
        let mut roud = vec![0u8];
        roud.extend_from_slice(&ts);
        let wrapped = build_minimal_png(Some(&roud), &[]);

        let unwrapper = PngHeaderUnwrapper::new();
        let res = unwrapper.unwrap_payload(&wrapped).unwrap();
        assert_eq!(res.payload.as_ref(), ts.as_slice());
        assert_eq!(res.content_type.as_deref(), Some("video/mp2t"));

        // Valid zlib-deflated roUd chunk
        let mut encoder = flate2::write::ZlibEncoder::new(Vec::new(), flate2::Compression::default());
        encoder.write_all(&ts).unwrap();
        let compressed = encoder.finish().unwrap();
        let mut deflated_roud = vec![ROUD_FLAG_DEFLATED];
        deflated_roud.extend_from_slice(&compressed);
        let wrapped_deflated = build_minimal_png(Some(&deflated_roud), &[]);
        let res_deflated = unwrapper.unwrap_payload(&wrapped_deflated).unwrap();
        assert_eq!(res_deflated.payload.as_ref(), ts.as_slice());
        assert_eq!(res_deflated.content_type.as_deref(), Some("video/mp2t"));

        // Inflated payload exceeding max_buffered_bytes must fail closed with PayloadTooLarge
        let capped = PngHeaderUnwrapper::with_limits(None, 64);
        assert!(matches!(
            capped.unwrap_payload(&wrapped_deflated),
            Err(ProxyError::PayloadTooLarge { limit: 64 })
        ));
    }

    #[test]
    fn enforces_max_buffered_bytes_cap() {
        let wrapped = build_minimal_png(None, b"0123456789abcdef");
        let unwrapper = PngHeaderUnwrapper::with_limits(None, 32);
        assert!(matches!(
            unwrapper.unwrap_payload(&wrapped),
            Err(ProxyError::PayloadTooLarge { limit: 32 })
        ));
        assert!(matches!(
            check_buffer_limit(WRAPPED_RESPONSE_HARD_LIMIT_BYTES, 1, WRAPPED_RESPONSE_HARD_LIMIT_BYTES),
            Err(ProxyError::PayloadTooLarge {
                limit: WRAPPED_RESPONSE_HARD_LIMIT_BYTES
            })
        ));
    }

    #[test]
    fn parses_single_byte_ranges_and_rejects_invalid_ones() {
        assert_eq!(
            parse_single_byte_range("bytes=2-5", 10).unwrap(),
            ByteRange { start: 2, end: 5 }
        );
        assert_eq!(
            parse_single_byte_range("bytes=5-", 10).unwrap(),
            ByteRange { start: 5, end: 9 }
        );
        assert_eq!(
            parse_single_byte_range("bytes=-4", 10).unwrap(),
            ByteRange { start: 6, end: 9 }
        );
        assert_eq!(
            parse_single_byte_range("bytes=-99", 10).unwrap(),
            ByteRange { start: 0, end: 9 }
        );
        assert!(parse_single_byte_range("bytes=10-12", 10).is_err());
        assert!(parse_single_byte_range("bytes=6-3", 10).is_err());
        assert!(parse_single_byte_range("bytes=-0", 10).is_err());
        assert!(parse_single_byte_range("bytes=0-1, 2-3", 10).is_err());
        assert!(parse_single_byte_range("items=0-2", 10).is_err());
    }
}
