use super::{height, HashSet, LazyLock, Reader, Regex};
use crate::{put_int, put_text};
use serde_json::Value;

// Reserve the first group for the active line, preserving source encounter order elsewhere.
pub(super) fn episode_window(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let limit = usize::try_from(r.int()?).ok()?;
    let active = r.text()?;
    let episode = r.int()?;
    let mut lines: Vec<Vec<(usize, i32)>> = Vec::new();
    let mut by_id = std::collections::HashMap::new();
    for index in 0..r.count()? {
        let id = r.text()?;
        let group = *by_id.entry(id).or_insert_with(|| {
            lines.push(Vec::new());
            lines.len() - 1
        });
        lines[group].push((index, r.int()?));
    }
    r.finish()?;
    let selected = *by_id.get(active)?;
    lines[..=selected].rotate_right(1);
    lines.truncate(limit);
    let size = limit.checked_div(lines.len())?;
    Some(crate::wire::indices(lines.iter().flat_map(|line| {
        let center = line.iter().position(|(_, n)| *n == episode).unwrap_or(0);
        let start = center
            .saturating_sub(size / 2)
            .min(line.len().saturating_sub(size));
        line.iter().skip(start).take(size).map(|&(i, _)| i)
    })))
}

#[test]
fn episode_window_keeps_active_line_first_and_clamps_per_source() {
    let mut frame = Vec::new();
    put_int(&mut frame, 4);
    put_text(&mut frame, "b");
    put_int(&mut frame, 3);
    put_int(&mut frame, 6);
    for i in 1..=3 {
        for source in ["a", "b"] {
            put_text(&mut frame, source);
            put_int(&mut frame, i);
        }
    }
    assert_eq!(
        super::run(421, &frame),
        Some(crate::wire::indices([3, 5, 2, 4]))
    );
    frame[..4].copy_from_slice(&1i32.to_be_bytes());
    assert_eq!(super::run(421, &frame), Some(crate::wire::indices([5])));
    frame.pop();
    assert!(super::run(421, &frame).is_none());
}

// Both anime providers use an explicit source first, then the selected line or display order.
pub(super) fn episode(mut reader: Reader<'_>) -> Option<Vec<u8>> {
    let number = reader.int()?;
    let source = reader.text()?;
    let preferred = match reader.int()? {
        0 => None,
        1 => Some(reader.text()?),
        _ => return None,
    };
    let mut first = None;
    let mut selected = None;
    for i in 0..reader.count()? {
        let n = reader.int()?;
        let id = reader.text()?;
        let line = reader.text()?;
        if n == number {
            if source.is_empty() {
                first.get_or_insert(i);
                if preferred == Some(line) {
                    selected.get_or_insert(i);
                }
            } else if source == id {
                selected.get_or_insert(i);
            }
        }
    }
    reader.finish()?;
    Some(
        selected
            .or(first)
            .map_or(-1, |i| i as i32)
            .to_be_bytes()
            .to_vec(),
    )
}

pub(super) fn missav(mut reader: Reader<'_>) -> Option<Vec<u8>> {
    let mut urls = HashSet::new();
    let mut labels = HashSet::new();
    let mut entries = Vec::new();
    let mut out = Vec::new();
    for _ in 0..reader.count()? {
        let block = reader.text()?;
        // Consume the whole packet, but ignore ads after the first stream block.
        if !entries.is_empty() {
            continue;
        }
        if let Some(vtt) = pattern!(r#"(?i)https?://[^'"\s]+\.vtt(?:\?[^'"\s]*)?"#).find(block) {
            // An empty quality marks another candidate if Android rejects an earlier URL.
            if !out.is_empty() {
                put_text(&mut out, "");
            }
            put_text(&mut out, vtt.as_str());
        }
        if let Some(m) =
            pattern!(r#"https?://[^'"\s]+?/[0-9a-f-]{32,36}/playlist\.m3u8"#).find(block)
        {
            urls.insert(m.as_str());
            entries.push(("auto".to_owned(), m.as_str()));
        }
        for c in
            pattern!(r#"(?i)source([0-9]{3,4})\s*=\s*['"](https?://[^'"\s]+\.m3u8[^'"\s]*)['"]"#)
                .captures_iter(block)
        {
            let tier = match c[1].parse::<i32>().ok()? {
                1200.. => 720,
                800.. => 480,
                n => n,
            };
            let url = c.get(2)?.as_str();
            if !urls.contains(url) && labels.insert(tier) {
                urls.insert(url);
                entries.push((format!("{tier}p"), url));
            }
        }
    }
    reader.finish()?;
    entries
        .sort_by_cached_key(|(label, _)| std::cmp::Reverse((label == "auto", height(label, true))));
    if out.is_empty() {
        put_text(&mut out, "");
    }
    for (label, url) in entries {
        put_text(&mut out, &label);
        put_text(&mut out, url);
    }
    Some(out)
}

pub(super) fn definitions(input: &[u8]) -> Option<Vec<u8>> {
    let defs: Vec<Value> = serde_json::from_slice(input).ok()?;
    let mut out = Vec::new();
    for item in defs {
        let Some(url) = item["videoUrl"].as_str().map(str::trim) else {
            continue;
        };
        if !url.starts_with("http://") && !url.starts_with("https://") {
            continue;
        }
        let format = match item["format"]
            .as_str()
            .unwrap_or_default()
            .to_ascii_lowercase()
            .as_str()
        {
            "mp4" => "mp4",
            "hls" => "hls",
            _ if url
                .split('?')
                .next()?
                .to_ascii_lowercase()
                .ends_with(".m3u8") =>
            {
                "hls"
            }
            _ => "mp4",
        };
        let number = |v: &Value| {
            v.as_i64()
                .and_then(|n| i32::try_from(n).ok())
                .or_else(|| v.as_str()?.parse::<i32>().ok())
        };
        let height = number(&item["height"])
            .or_else(|| number(&item["quality"]))
            .or_else(|| item["quality"].as_str()?.strip_suffix('p')?.parse().ok())
            .unwrap_or_default();
        put_int(&mut out, height);
        put_text(&mut out, format);
        put_text(&mut out, url);
    }
    Some(out)
}

pub(super) fn flashvars(script: &str) -> Vec<u8> {
    let mut out = Vec::new();
    for c in pattern!(
        r#"([A-Za-z_][A-Za-z0-9_]*)\s*:\s*(?:"((?:\\.|[^"\\\r\n])*)"|'((?:\\.|[^'\\\r\n])*)')"#
    )
    .captures_iter(script)
    {
        if let Some(value) = c.get(2).or_else(|| c.get(3)) {
            put_text(&mut out, &c[1]);
            put_text(&mut out, value.as_str());
        }
    }
    out
}

// Input contains validated media file names only. Keep signed query strings in the host.
pub(super) fn ranked(kind: i32, mut reader: Reader<'_>) -> Option<Vec<u8>> {
    let original = reader.int()?;
    let mut sources = Vec::new();
    let mut seen = HashSet::new();
    let mut initial_labels = HashSet::new();
    let hls_mime = "application/vnd.apple.mpegurl";
    for index in 0..reader.count()? {
        let file = reader.text()?;
        let name = reader.text()?;
        let declared = reader.text()?;
        let download = reader.int()?;
        let mut hls = file.to_ascii_lowercase().ends_with(".m3u8");
        let (quality, label, mime) = if kind == 125 {
            let (quality, label) = if name.eq_ignore_ascii_case("Source") {
                (
                    "Source".to_owned(),
                    if original > 0 {
                        format!("{original}p 原画")
                    } else {
                        "原画".to_owned()
                    },
                )
            } else {
                let s = name.strip_suffix('p').unwrap_or(name);
                let Some(n) = s.strip_suffix('P').unwrap_or(s).parse::<i32>().ok() else {
                    continue;
                };
                (format!("{n}p"), format!("{n}p"))
            };
            (
                quality,
                label,
                if hls { hls_mime } else { "video/mp4" }.to_owned(),
            )
        } else {
            let ty = declared.to_lowercase();
            hls |= ty.contains("mpegurl");
            let mime = if hls {
                hls_mime.to_owned()
            } else if ty.starts_with("video/") {
                ty.split(';').next()?.trim().to_owned()
            } else if file.to_ascii_lowercase().ends_with(".mp4") {
                "video/mp4".to_owned()
            } else if file.to_ascii_lowercase().ends_with(".webm") {
                "video/webm".to_owned()
            } else {
                String::new()
            };
            let mut n = height(name, true);
            if n == 0 {
                n = height(file, false)
            }
            let mut label = if n > 0 {
                format!("{n}p")
            } else if hls {
                "自动".to_owned()
            } else {
                "原画".to_owned()
            };
            if !initial_labels.insert(label.clone()) {
                label.push_str(if hls { " · HLS" } else { " · MP4" });
            }
            (label.clone(), label, mime)
        };
        if !seen.insert((label.clone(), download)) {
            continue;
        }
        let n = height(&label, true);
        let rank = if quality == "Source" && n == 0 {
            i32::MAX
        } else {
            n
        };
        sources.push((rank, index, quality, label, mime));
    }
    reader.finish()?;
    sources.sort_by_key(|s| std::cmp::Reverse(s.0));
    let mut out = Vec::new();
    for (_, i, quality, label, mime) in sources {
        put_int(&mut out, i as i32);
        put_text(&mut out, &quality);
        put_text(&mut out, &label);
        put_text(&mut out, &mime);
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn choose_line_without_overriding_an_explicit_source() {
        for (source, expected) in [("", 1), ("a", 0), ("c", -1)] {
            let mut input = Vec::new();
            put_int(&mut input, 1);
            put_text(&mut input, source);
            put_int(&mut input, 1);
            put_text(&mut input, "line2");
            put_int(&mut input, 2);
            for (id, line) in [("a", "line1"), ("b", "line2")] {
                put_int(&mut input, 1);
                put_text(&mut input, id);
                put_text(&mut input, line);
            }
            let bytes = episode(Reader(&input)).unwrap();
            assert_eq!(Reader(&bytes).int(), Some(expected));
            input.pop();
            assert!(episode(Reader(&input)).is_none());
        }
    }

    #[test]
    fn missav_large_blocks_keep_vtt_candidates_and_empty_results() {
        let mut input = Vec::new();
        put_int(&mut input, 1);
        put_text(&mut input, &" ".repeat(2 << 20));
        assert_eq!(missav(Reader(&input)).unwrap(), [0; 4]);
        input[..4].copy_from_slice(&3_i32.to_be_bytes());
        put_text(&mut input, "https://bad@host/a.vtt");
        let playlist = "https://a/0123456789abcdef0123456789abcdef/playlist.m3u8";
        put_text(
            &mut input,
            &format!("https://a/B.VTT?q=1 SOURCE720='{playlist}'"),
        );
        let data = missav(Reader(&input)).unwrap();
        let mut r = Reader(&data);
        for expected in [
            "https://bad@host/a.vtt",
            "",
            "https://a/B.VTT?q=1",
            "auto",
            playlist,
        ] {
            assert_eq!(r.text(), Some(expected));
        }
        r.finish().unwrap();
    }

    #[test]
    fn playlist_selection_and_deduplication() {
        let mut input = Vec::new();
        put_int(&mut input, 3);
        put_text(&mut input, "'https://a/s.vtt?x=1'");
        put_text(&mut input,"source800='https://a/1.m3u8';source1200='https://a/2.m3u8';source360='https://a/2.m3u8'");
        put_text(&mut input, "source360='https://a/3.m3u8'");
        let bytes = missav(Reader(&input)).unwrap();
        let mut result = Reader(&bytes);
        for text in [
            "https://a/s.vtt?x=1",
            "720p",
            "https://a/2.m3u8",
            "480p",
            "https://a/1.m3u8",
        ] {
            assert_eq!(result.text(), Some(text));
        }
        assert!(result.finish().is_some());
    }

    #[test]
    fn media_format_and_quality_priority() {
        let bytes=definitions(br#"[{"videoUrl":"file://x"},{"videoUrl":"https://x/a.M3U8?t=1","quality":"720p"},{"videoUrl":"https://x/a.mp4","quality":480,"height":360}]"#).unwrap();
        let mut r = Reader(&bytes);
        for (h, fmt, url) in [
            (720, "hls", "https://x/a.M3U8?t=1"),
            (360, "mp4", "https://x/a.mp4"),
        ] {
            assert_eq!(r.int(), Some(h));
            assert_eq!(r.text(), Some(fmt));
            assert_eq!(r.text(), Some(url));
        }
        assert!(r.finish().is_some());
        assert!(definitions(b"[{a:'test'}]").is_none());
    }

    #[test]
    fn stream_order_and_duplicate_labels() {
        let mut input = vec![0; 4];
        put_int(&mut input, 4);
        for (file, name) in [
            ("a.mp4", "Source"),
            ("b.m3u8", "720p"),
            ("c.mp4", "720p"),
            ("d-1080p.mp4", "preview"),
        ] {
            put_text(&mut input, file);
            put_text(&mut input, name);
            put_text(&mut input, "");
            put_int(&mut input, 0);
        }
        for (op, expected) in [
            (125, vec![(0, "原画"), (1, "720p")]),
            (
                126,
                vec![(3, "1080p"), (1, "720p"), (2, "720p · MP4"), (0, "原画")],
            ),
        ] {
            let bytes = ranked(op, Reader(&input)).unwrap();
            let mut r = Reader(&bytes);
            for (index, label) in expected {
                assert_eq!(r.int(), Some(index));
                r.text().unwrap();
                assert_eq!(r.text(), Some(label));
                assert!(r.text().unwrap().contains('/'));
            }
            assert!(r.finish().is_some());
        }
    }

    #[test]
    fn flashvars_keep_js_escapes() {
        let bytes = flashvars(r#"name:'a\'b', code:123, url_2:"https:\/\/a""#);
        let mut r = Reader(&bytes);
        for s in ["name", r"a\'b", "url_2", r"https:\/\/a"] {
            assert_eq!(r.text(), Some(s));
        }
        assert!(r.finish().is_some());
    }
}
