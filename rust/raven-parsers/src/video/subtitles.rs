//! Batch preprocessing for the player. No URI, subtitle permission or playback state
//! crosses the boundary. Position queries use the completed index in the player.
use super::{indices, LazyLock, Reader, Regex};
use crate::{put_int, put_text, MAX_BYTES};
use std::collections::HashMap;

// Same document guard and final display interval as AudioSubtitleTimeline.kt.
const MAX_CUE_GROUPS: usize = 25_000;
const DEFAULT_LYRIC_LINE_MS: i64 = 5_000;
// Op 140: only a successful status is followed by cue records.
const LYRICS_OK: i32 = 0;
const NO_LYRICS: i32 = 1;
const TOO_MANY_CUES: i32 = 2;

fn time(s: &str) -> Option<(i64, &str)> {
    // Bound the prefix scan. A malformed, unterminated timestamp must not force a
    // scan of the rest of a long lyric on every tag.
    let bytes = s.as_bytes();
    let digit = |i: usize| {
        bytes
            .get(i)
            .filter(|b| b.is_ascii_digit())
            .map(|b| i64::from(b - b'0'))
    };
    if bytes.first() != Some(&b'[') {
        return None;
    }
    let mut pos = 1;
    let mut minutes = 0;
    while pos <= 6 {
        let Some(d) = digit(pos) else { break };
        minutes = minutes * 10 + d;
        pos += 1;
    }
    if pos == 1 || bytes.get(pos) != Some(&b':') {
        return None;
    }
    let seconds = digit(pos + 1)? * 10 + digit(pos + 2)?;
    if seconds > 59 {
        return None;
    }
    pos += 3;
    let mut ms = 0;
    if matches!(bytes.get(pos), Some(b'.' | b':')) {
        pos += 1;
        ms = digit(pos)? * 100;
        pos += 1;
        for multiplier in [10, 1] {
            let Some(d) = digit(pos) else { break };
            ms += d * multiplier;
            pos += 1;
        }
    }
    if bytes.get(pos) != Some(&b']') {
        return None;
    }
    Some((minutes * 60_000 + seconds * 1_000 + ms, s.get(pos + 1..)?))
}

pub(super) fn lyrics(text: &str) -> Option<Vec<u8>> {
    let offset =
        pattern!(r"(?i)(?:\A|[\r\n\u{85}\u{2028}\u{2029}])\s*\[offset:\s*([+-]?[0-9]{1,9})\s*\]")
            .captures(text)
            .and_then(|c| c[1].parse::<i64>().ok())
            .unwrap_or_default();
    let mut labels = Vec::new();
    let mut cues = Vec::new();
    for line in text.split(['\r', '\n']) {
        let mut remaining = line.trim_start();
        let begin = cues.len();
        while let Some((ms, next)) = time(remaining) {
            if cues.len() >= MAX_CUE_GROUPS {
                return Some(TOO_MANY_CUES.to_be_bytes().to_vec());
            }
            cues.push((ms - offset, labels.len()));
            remaining = next;
        }
        if begin != cues.len() {
            labels.push(remaining.trim());
        }
    }
    if !labels.iter().any(|s| !s.is_empty()) {
        return Some(NO_LYRICS.to_be_bytes().to_vec());
    }
    cues.sort_by_key(|(start, _)| *start);
    let mut out = Vec::with_capacity(4 + cues.len() * 20);
    put_int(&mut out, LYRICS_OK);
    // Repeated timestamps on one line should share the text. Intern groups by source
    // line index so even a long repeated chorus takes only one copy in the JNI frame.
    let mut single = vec![None; labels.len()];
    let mut written = HashMap::new();
    let mut group = 0;
    let mut start = 0;
    while start < cues.len() {
        let at = cues[start].0;
        let mut end = start + 1;
        while end < cues.len() && cues[end].0 == at {
            end += 1
        }
        let until = cues
            .get(end)
            .map_or(at + DEFAULT_LYRIC_LINE_MS, |cue| cue.0);
        out.extend_from_slice(&at.to_be_bytes());
        out.extend_from_slice(&until.to_be_bytes());
        if end == start + 1 {
            let id = cues[start].1;
            let reference = *single[id].get_or_insert(group);
            put_int(&mut out, reference);
            if reference == group {
                if out.len() + 4 + labels[id].len() > MAX_BYTES {
                    return None;
                }
                put_text(&mut out, labels[id]);
            }
        } else {
            let ids: Vec<usize> = cues[start..end].iter().map(|(_, i)| *i).collect();
            if let Some(previous) = written.get(&ids) {
                put_int(&mut out, *previous);
            } else {
                let length = ids
                    .iter()
                    .try_fold(ids.len() - 1, |n, &i| n.checked_add(labels[i].len()))?;
                if length.checked_add(out.len() + 8)? > MAX_BYTES {
                    return None;
                }
                put_int(&mut out, group);
                put_int(&mut out, length as i32);
                for (i, &id) in ids.iter().enumerate() {
                    if i > 0 {
                        out.push(b'\n');
                    }
                    out.extend_from_slice(labels[id].as_bytes());
                }
                written.insert(ids, group);
            }
        }
        group += 1;
        start = end;
    }
    Some(out)
}

/// Stable display order and precomputed boundaries for arbitrary overlapping Media3
/// cue groups. All values stay in microseconds, including submillisecond changes.
pub(super) fn index(mut request: Reader<'_>) -> Option<Vec<u8>> {
    let n = request.count()?;
    if n > MAX_CUE_GROUPS {
        return None;
    }
    let mut groups = Vec::with_capacity(n);
    let mut changes = Vec::with_capacity(n * 2);
    for i in 0..n {
        let start = request.long()?;
        let end = request.long()?;
        if end <= start {
            return None;
        }
        groups.push((i, start, end));
        changes.extend_from_slice(&[start, end]);
    }
    request.finish()?;
    groups.sort_by_key(|group| group.1);
    changes.sort_unstable();
    changes.dedup();
    let mut out = indices(groups.iter().map(|g| g.0));
    out.reserve(8 * (n + changes.len()) + 4);
    let mut max_end = i64::MIN;
    for (_, _, end) in groups {
        max_end = max_end.max(end);
        out.extend_from_slice(&max_end.to_be_bytes());
    }
    put_int(&mut out, changes.len() as i32);
    for time in changes {
        out.extend_from_slice(&time.to_be_bytes());
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn decode(input: &str) -> Vec<(i64, i64, String)> {
        let data = lyrics(input).unwrap();
        let mut r = Reader(&data);
        assert_eq!(r.int(), Some(LYRICS_OK));
        let mut rows: Vec<(i64, i64, String)> = Vec::new();
        while !r.0.is_empty() {
            let (start, end, reference) = (
                r.long().unwrap(),
                r.long().unwrap(),
                r.int().unwrap() as usize,
            );
            let label = if reference == rows.len() {
                r.text().unwrap().to_owned()
            } else {
                rows[reference].2.clone()
            };
            rows.push((start, end, label));
        }
        rows
    }

    #[test]
    fn lrc_time_accepts_only_valid_prefixes() {
        for s in [
            "[1:60]",
            "[00:0]",
            "[1:00.1234]",
            "[1:00.]",
            "[1111111:10]",
            "[1:01x]",
            "[1:02.中]",
            "[ar:1]",
            "[1:é]",
        ] {
            assert!(time(s).is_none(), "{s}");
        }
        assert_eq!(time("[0:59:2]tail"), Some((59_200, "tail")));
        assert_eq!(time("[999999:59.999]"), Some((59_999_999_999, "")));
    }

    #[test]
    fn lrc_translation_offset_and_silence() {
        let input="[ar:元]\r[0:03.00][00:08.0]再次相遇  \r\n[00:03.000]また会った\n[0:05]\n[OFFSET:+200]\n[offset:-111]";
        assert_eq!(
            decode(input),
            vec![
                (2800, 4800, "再次相遇\nまた会った".to_owned()),
                (4800, 7800, String::new()),
                (7800, 12800, "再次相遇".to_owned()),
            ]
        );
        assert_eq!(
            decode("[offset:-30]\n[1:02:45] [1:03]文字")[0],
            (62480, 67480, "[1:03]文字".to_owned())
        );
        assert_eq!(decode("[00:00.100]early\n[offset:200]")[0].0, -100);
    }

    #[test]
    fn lrc_shares_chorus() {
        let chorus = "歌".repeat(8192);
        let input = format!("[0:10][0:20][0:30]{chorus}");
        let encoded = lyrics(&input).unwrap();
        assert_eq!(encoded.len(), 4 + 3 * 20 + 4 + chorus.len());
        assert_eq!(decode(&input)[2].2, chorus);
    }

    #[test]
    fn lrc_missing_or_invalid_lyrics_return_only_the_status() {
        for input in [
            "",
            " \t\n",
            "[ar:artist]\nno timestamps",
            "[01:60]bad",
            "[01:01]   \n[01:02]",
        ] {
            assert_eq!(lyrics(input).unwrap(), NO_LYRICS.to_be_bytes(), "{input:?}");
        }
    }

    #[test]
    fn lrc_cue_limit_counts_timestamps_before_grouping() {
        let mut input = "[0:01]test\n".repeat(MAX_CUE_GROUPS);
        assert_eq!(decode(&input).len(), 1);
        input.push_str("[0:01]test");
        assert_eq!(lyrics(&input).unwrap(), TOO_MANY_CUES.to_be_bytes());
    }

    #[test]
    fn stable_index_retains_equal_starts_overlaps_and_gaps() {
        let mut bytes = Vec::new();
        put_int(&mut bytes, 4);
        for (start, end) in [
            (2000_i64, 3000_i64),
            (1000, 6000),
            (2000, 4000),
            (8000, 8500),
        ] {
            bytes.extend_from_slice(&start.to_be_bytes());
            bytes.extend_from_slice(&end.to_be_bytes());
        }
        let data = index(Reader(&bytes)).unwrap();
        let mut r = Reader(&data);
        for i in [4, 1, 0, 2, 3] {
            assert_eq!(r.int(), Some(i));
        }
        for end in [6000, 6000, 6000, 8500] {
            assert_eq!(r.long(), Some(end));
        }
        assert_eq!(r.int(), Some(7));
        for t in [1000, 2000, 3000, 4000, 6000, 8000, 8500] {
            assert_eq!(r.long(), Some(t));
        }
        assert!(r.finish().is_some());
        bytes.pop();
        assert!(index(Reader(&bytes)).is_none());
    }
}
