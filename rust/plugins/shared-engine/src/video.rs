use std::collections::HashSet;

use crate::kit_ops::{KitOps, ParsedStream};

const PNG_MAGIC: [u8; 8] = [0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A];

/// Parses human-readable duration strings such as `01:23:45`, `12:34`, `5m20s`, or `90s`.
pub fn parse_duration_seconds(raw: &str) -> Option<u32> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return None;
    }
    if trimmed.contains(':') {
        let parts: Vec<u32> = trimmed
            .split(':')
            .map(|p| p.trim().parse::<u32>().ok())
            .collect::<Option<Vec<_>>>()?;
        return match parts.as_slice() {
            [m, s] if *s < 60 => Some(m.saturating_mul(60).saturating_add(*s)),
            [h, m, s] if *m < 60 && *s < 60 => Some(
                h.saturating_mul(3600)
                    .saturating_add(m.saturating_mul(60))
                    .saturating_add(*s),
            ),
            _ => None,
        };
    }

    let lower = trimmed.to_ascii_lowercase();
    let mut total: u32 = 0;
    let mut buf = String::new();
    let mut matched_unit = false;
    for ch in lower.chars() {
        if ch.is_ascii_digit() {
            buf.push(ch);
        } else if !buf.is_empty() {
            let val: u32 = buf.parse().ok()?;
            buf.clear();
            match ch {
                'h' => {
                    total = total.saturating_add(val.saturating_mul(3600));
                    matched_unit = true;
                }
                'm' => {
                    total = total.saturating_add(val.saturating_mul(60));
                    matched_unit = true;
                }
                's' => {
                    total = total.saturating_add(val);
                    matched_unit = true;
                }
                _ => {}
            }
        }
    }
    if matched_unit {
        Some(total)
    } else if !buf.is_empty() {
        buf.parse().ok()
    } else {
        None
    }
}

/// Parses video quality labels such as `4K`, `2160p`, `1080p HD`, `720p`, `HD`, `SD`.
pub fn parse_quality_height(label: &str) -> Option<u32> {
    let lower = label.trim().to_ascii_lowercase();
    if lower.is_empty() {
        return None;
    }
    if lower.contains("4k") || lower.contains("2160") {
        return Some(2160);
    }
    if lower.contains("1440") || lower.contains("2k") {
        return Some(1440);
    }
    for h in [1080u32, 720, 480, 360, 240, 144] {
        if lower.contains(&h.to_string()) {
            return Some(h);
        }
    }
    if lower.contains("fhd") {
        return Some(1080);
    }
    if lower.contains("hd") {
        return Some(720);
    }
    if lower.contains("sd") {
        return Some(480);
    }
    None
}

/// Extracts unique `.m3u8` / `.mp4` stream URLs from raw HTML and any Dean Edwards Base62
/// packed scripts, sorted by inferred quality height descending.
pub fn extract_stream_urls_from_html_or_packed(
    kit: &dyn KitOps,
    html: &str,
    base_url: &str,
) -> Vec<ParsedStream> {
    let mut sources = Vec::with_capacity(4);
    sources.push(html.to_string());
    sources.extend(kit.base62_unpack_all(html));

    let mut seen = HashSet::new();
    let mut streams = Vec::new();
    let pattern = r#"https?://[^\s"'<>\\]+\.(?:m3u8|mp4)(?:\?[^\s"'<>\\]*)?"#;

    for blob in sources {
        for raw_url in kit.regex_find_all(pattern, &blob, 0) {
            let cleaned = raw_url.replace("\\/", "/");
            let Some(resolved) = kit.resolve_url(base_url, &cleaned) else {
                continue;
            };
            if !seen.insert(resolved.clone()) {
                continue;
            }
            let path_lower = resolved
                .split('?')
                .next()
                .unwrap_or(&resolved)
                .to_ascii_lowercase();
            let is_hls = path_lower.ends_with(".m3u8");
            let quality_height = parse_quality_height(&resolved);
            let label = quality_height
                .map(|h| format!("{h}p"))
                .unwrap_or_else(|| if is_hls { "HLS".to_string() } else { "MP4".to_string() });
            streams.push(ParsedStream {
                label,
                url: resolved,
                quality_height,
                mime_type: Some(
                    if is_hls {
                        "application/vnd.apple.mpegurl"
                    } else {
                        "video/mp4"
                    }
                    .to_string(),
                ),
                is_hls,
            });
        }
    }

    streams.sort_by(|a, b| b.quality_height.unwrap_or(0).cmp(&a.quality_height.unwrap_or(0)));
    streams
}

/// Fast 8-byte PNG signature probe used by media-transport hooks such as `RouPngProtocol`.
pub fn looks_like_png_wrapped_media(prefix: &[u8]) -> bool {
    prefix.len() >= PNG_MAGIC.len() && prefix[..PNG_MAGIC.len()] == PNG_MAGIC
}
