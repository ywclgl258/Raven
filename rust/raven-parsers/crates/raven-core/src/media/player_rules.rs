//! Player intro/outro skip rules, queue advancement, and audio track/folder decisions (op 731).
use super::flag;
use crate::{put_int, put_text, wire::Reader};
use regex::Regex;
use std::collections::{HashMap, HashSet};
use std::sync::LazyLock;

fn truncate_utf16(value: &str, max_units: usize) -> &str {
    let mut units = 0;
    for (idx, ch) in value.char_indices() {
        let width = ch.len_utf16();
        if units + width > max_units {
            return &value[..idx];
        }
        units += width;
    }
    value
}

fn series_key(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    static EPISODE_SUFFIX: LazyLock<Regex> = LazyLock::new(|| {
        Regex::new(
            r"(?i)[\s\-_]*(\[?(?:ep|episode|e|vol|part|pt)\.?\s*\d{1,4}\]?|第\s*\d{1,4}\s*[话話集期部卷回]|#\d{1,4}|\(\d{1,4}\)|\[\d{1,4}\]|\s+\d{1,3})\s*$",
        )
        .unwrap()
    });
    static WHITESPACE: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"\s+").unwrap());

    let media_id = r.text()?;
    let raw_title = r.text()?;
    let explicit = r.text()?.trim();
    let result = if !explicit.is_empty() {
        explicit.to_lowercase()
    } else {
        let stripped = EPISODE_SUFFIX.replace_all(raw_title, "");
        let collapsed = WHITESPACE.replace_all(&stripped, " ");
        let cleaned = collapsed.trim().to_lowercase();
        let trimmed_id = media_id.trim();
        if cleaned.encode_utf16().count() >= 2 && cleaned != trimmed_id.to_lowercase() {
            truncate_utf16(&cleaned, 96).to_owned()
        } else if trimmed_id.is_empty() {
            "default".to_owned()
        } else {
            trimmed_id.to_owned()
        }
    };
    let mut out = Vec::new();
    put_text(&mut out, &result);
    Some(out)
}

fn skip_prompt(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let has_rule = flag(r)?;
    let intro_start = r.long()?;
    let intro_end = r.long()?;
    let outro_start = r.long()?;
    let auto_skip = flag(r)?;
    let position = r.long()?;
    let duration = r.long()?;
    let intro_dismissed = flag(r)?;
    let outro_dismissed = flag(r)?;
    let mut out = Vec::new();
    if !has_rule || position < 0 {
        put_int(&mut out, 0);
        return Some(out);
    }
    if !intro_dismissed
        && intro_end > intro_start
        && position >= intro_start
        && position < intro_end.saturating_sub(500)
        && (duration <= 0 || intro_end < duration)
    {
        put_int(&mut out, 1);
        out.extend(intro_end.to_be_bytes());
        out.extend((intro_end - position).max(0).to_be_bytes());
        put_int(&mut out, i32::from(auto_skip));
        return Some(out);
    }
    if !outro_dismissed && outro_start > 0 && duration > outro_start.saturating_add(5_000) {
        let outro_trigger = (duration - outro_start).max(0);
        if position >= outro_trigger && position < duration.saturating_sub(1_000) {
            put_int(&mut out, 2);
            out.extend((duration - 500).max(outro_trigger).to_be_bytes());
            out.extend((duration - position).max(0).to_be_bytes());
            put_int(&mut out, i32::from(auto_skip));
            return Some(out);
        }
    }
    put_int(&mut out, 0);
    Some(out)
}

fn valid_repeat_mode(mode: &str) -> bool {
    matches!(mode, "OFF" | "ONE" | "ALL")
}

fn queue_can_advance(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let current = r.int()?;
    let count = r.int()?;
    let repeat_mode = r.text()?;
    if !valid_repeat_mode(repeat_mode) {
        return None;
    }
    let shuffle = flag(r)?;
    let allowed = repeat_mode != "ONE"
        && ((shuffle && count > 1)
            || current.saturating_add(1) < count
            || (repeat_mode == "ALL" && count > 1));
    let mut out = Vec::new();
    put_int(&mut out, i32::from(allowed));
    Some(out)
}

fn queue_advance_index(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let current = r.int()?;
    let count = r.int()?;
    let repeat_mode = r.text()?;
    if !valid_repeat_mode(repeat_mode) {
        return None;
    }
    let shuffle = flag(r)?;
    let random_offset = r.int()?;
    let next = if count <= 0 || repeat_mode == "ONE" {
        -1
    } else if shuffle && count > 1 {
        let offset = random_offset.clamp(0, count - 2);
        if offset >= current {
            offset + 1
        } else {
            offset
        }
    } else if current.saturating_add(1) < count {
        current + 1
    } else if repeat_mode == "ALL" && count > 1 {
        0
    } else {
        -1
    };
    let mut out = Vec::new();
    put_int(&mut out, next);
    Some(out)
}

const AUDIO_FORMAT_FOLDER_NAMES: &[&str] = &[
    "mp3", "wav", "flac", "m4a", "ogg", "opus", "aac", "audio", "lossless", "mp3版", "wav版",
];

const BASE_AUDIO_FOLDER_NAMES: &[&str] = &[
    "本編",
    "本篇",
    "本篇音声",
    "基础音频",
    "基礎音聲",
    "基础音声",
    "base",
    "main",
    "本编",
];

fn normalize_audio_folder_path_str(raw: &str) -> Option<String> {
    let mut segments: Vec<&str> = raw
        .split('/')
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .collect();
    if segments.is_empty() {
        return None;
    }
    if let Some(last) = segments.last() {
        let lower = last.to_lowercase();
        if AUDIO_FORMAT_FOLDER_NAMES.contains(&lower.as_str()) {
            segments.pop();
        }
    }
    let joined = segments.join("/");
    if joined.trim().is_empty() {
        None
    } else {
        Some(joined)
    }
}

fn put_optional_text(out: &mut Vec<u8>, value: Option<&str>) {
    match value {
        Some(s) => {
            put_int(out, 1);
            put_text(out, s);
        }
        None => put_int(out, 0),
    }
}

fn audio_folder_normalize(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let raw = r.text()?;
    let mut out = Vec::new();
    put_optional_text(&mut out, normalize_audio_folder_path_str(raw).as_deref());
    Some(out)
}

fn audio_default_folder(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let folders = r.strings()?;
    let mut out = Vec::new();
    if folders.len() < 2 {
        put_int(&mut out, 0);
        return Some(out);
    }
    let preferred = folders
        .iter()
        .enumerate()
        .filter_map(|(index, folder)| {
            let lower = folder.trim().to_lowercase();
            let priority = BASE_AUDIO_FOLDER_NAMES
                .iter()
                .position(|base| base.to_lowercase() == lower)?;
            Some((priority, index, *folder))
        })
        .min_by_key(|(priority, index, _)| (*priority, *index))
        .map(|(_, _, folder)| folder);
    put_optional_text(&mut out, Some(preferred.unwrap_or(folders[0])));
    Some(out)
}

fn parse_audio_track_entry_parts(
    index: i32,
    raw_label: &str,
    quality: &str,
) -> (String, Option<String>, String) {
    let trimmed = raw_label.trim();
    let separator = " · ";
    let (folder, raw_title) = match trimmed.rfind(separator) {
        Some(idx) if idx > 0 => (
            normalize_audio_folder_path_str(trimmed[..idx].trim()),
            trimmed[idx + separator.len()..].trim(),
        ),
        _ => (None, trimmed),
    };
    let title = if raw_title.trim().is_empty() {
        format!("音轨 {}", index + 1)
    } else {
        raw_title.to_owned()
    };
    (title, folder, quality.trim().to_uppercase())
}

fn audio_track_entry(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let index = r.int()?;
    let raw_label = r.text()?;
    let quality = r.text()?;
    let (title, folder, norm_quality) = parse_audio_track_entry_parts(index, raw_label, quality);
    let mut out = Vec::new();
    put_text(&mut out, &title);
    put_optional_text(&mut out, folder.as_deref());
    put_text(&mut out, &norm_quality);
    Some(out)
}

fn audio_track_identity(label: &str, quality: &str) -> (Option<String>, String) {
    let (entry_title, entry_folder, _) = parse_audio_track_entry_parts(0, label, quality);
    let title = match entry_title.rfind(" (") {
        Some(idx) => {
            let suffix = &entry_title[idx + 2..];
            if suffix.ends_with(')')
                && suffix.contains(':')
                && suffix[..suffix.len() - 1]
                    .chars()
                    .all(|c| c.is_ascii_digit() || c == ':')
            {
                &entry_title[..idx]
            } else {
                entry_title.as_str()
            }
        }
        None => entry_title.as_str(),
    };
    let name = title.strip_suffix(" [字幕]").unwrap_or(title);
    let stem = match name.rfind('.') {
        Some(dot) if name[dot + 1..].to_lowercase() == quality.to_lowercase() => &name[..dot],
        _ => name,
    };
    (entry_folder, stem.to_owned())
}

fn audio_local_replacements(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let orig_count = r.count()?;
    let mut original = Vec::with_capacity(orig_count);
    for _ in 0..orig_count {
        original.push((r.text()?, r.text()?));
    }
    let local_count = r.count()?;
    let mut local = Vec::with_capacity(local_count);
    for _ in 0..local_count {
        local.push((r.text()?, r.text()?, r.text()?));
    }

    type TrackIdentity = (Option<String>, String);
    let mut by_label: HashMap<&str, Vec<usize>> = HashMap::new();
    let mut by_identity: HashMap<TrackIdentity, Vec<usize>> = HashMap::new();
    for (li, (label, quality, _)) in local.iter().enumerate() {
        by_label.entry(*label).or_default().push(li);
        by_identity
            .entry(audio_track_identity(label, quality))
            .or_default()
            .push(li);
    }

    let mut orig_groups: Vec<(TrackIdentity, Vec<usize>)> = Vec::new();
    let mut orig_group_pos: HashMap<TrackIdentity, usize> = HashMap::new();
    for (oi, (label, quality)) in original.iter().enumerate() {
        let key = audio_track_identity(label, quality);
        if let Some(&pos) = orig_group_pos.get(&key) {
            orig_groups[pos].1.push(oi);
        } else {
            let pos = orig_groups.len();
            orig_group_pos.insert(key.clone(), pos);
            orig_groups.push((key, vec![oi]));
        }
    }

    let mut pairs: Vec<(usize, usize)> = Vec::new();
    for (key, orig_indices) in orig_groups {
        let candidates = by_identity.get(&key).map(Vec::as_slice).unwrap_or(&[]);
        let mut exact: Vec<(usize, usize)> = Vec::new();
        let mut distinct_urls: HashSet<&str> = HashSet::new();
        for &oi in &orig_indices {
            if let Some(matches) = by_label.get(original[oi].0) {
                if matches.len() == 1 {
                    let li = matches[0];
                    exact.push((oi, li));
                    distinct_urls.insert(local[li].2);
                }
            }
        }
        if exact.len() == orig_indices.len() && distinct_urls.len() == orig_indices.len() {
            pairs.extend(exact);
        } else if candidates.len() == orig_indices.len() {
            pairs.extend(orig_indices.into_iter().zip(candidates.iter().copied()));
        }
    }

    let mut out = Vec::new();
    put_int(&mut out, pairs.len() as i32);
    for (oi, li) in pairs {
        put_int(&mut out, oi as i32);
        put_int(&mut out, li as i32);
    }
    Some(out)
}

fn progress_should_save(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let force = flag(r)?;
    let completed = flag(r)?;
    let effective_pos = r.long()?;
    let reached_ready = flag(r)?;
    let user_seeked = flag(r)?;
    let has_resumed_from = flag(r)?;
    let resumed_from_ms = r.long()?;
    let is_video_frame_ready = flag(r)?;
    let is_playing = flag(r)?;
    let same_last_key = flag(r)?;
    let last_completed = flag(r)?;
    let last_saved_pos = r.long()?;
    let delta_threshold = r.long()?;
    let should_save = if !completed && effective_pos <= 0 {
        force
            && (reached_ready || user_seeked)
            && !(has_resumed_from
                && resumed_from_ms > 0
                && !user_seeked
                && !is_video_frame_ready
                && !is_playing)
    } else {
        force
            || completed
            || !same_last_key
            || last_completed != completed
            || effective_pos.abs_diff(last_saved_pos) >= delta_threshold.max(0) as u64
    };
    let mut out = Vec::new();
    put_int(&mut out, i32::from(should_save));
    Some(out)
}

pub(super) fn run(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    match r.text()? {
        "SERIES_KEY" => series_key(r),
        "SKIP_PROMPT" => skip_prompt(r),
        "QUEUE_CAN_ADVANCE" => queue_can_advance(r),
        "QUEUE_ADVANCE_INDEX" => queue_advance_index(r),
        "AUDIO_FOLDER_NORMALIZE" => audio_folder_normalize(r),
        "AUDIO_DEFAULT_FOLDER" => audio_default_folder(r),
        "AUDIO_TRACK_ENTRY" => audio_track_entry(r),
        "AUDIO_LOCAL_REPLACEMENTS" => audio_local_replacements(r),
        "PROGRESS_SHOULD_SAVE" => progress_should_save(r),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::media;

    fn packet(action: &str) -> Vec<u8> {
        let mut data = Vec::new();
        put_text(&mut data, action);
        data
    }

    #[test]
    fn series_key_normalizes_chinese_english_explicit_and_long_titles() {
        for (id, title, explicit, expected) in [
            ("ep1", "Cyber Odyssey EP01", "", "cyber odyssey"),
            ("ep2", "Cyber Odyssey 第02集", "", "cyber odyssey"),
            ("ep3", "Cyber Odyssey [03]", "", "cyber odyssey"),
            ("ep4", "Ignored", "  Series-A  ", "series-a"),
            ("clip-1", "A", "", "clip-1"),
            ("", "x", "", "default"),
        ] {
            let mut data = packet("SERIES_KEY");
            for s in [id, title, explicit] {
                put_text(&mut data, s);
            }
            let out = media::run(731, &data).unwrap();
            let mut r = Reader(&out);
            assert_eq!(r.text(), Some(expected));
            assert!(r.finish().is_some());
        }
        let mut long_data = packet("SERIES_KEY");
        put_text(&mut long_data, "id");
        put_text(&mut long_data, &"a".repeat(120));
        put_text(&mut long_data, "");
        let out = media::run(731, &long_data).unwrap();
        assert_eq!(Reader(&out).text().unwrap().len(), 96);
    }

    #[test]
    fn skip_prompt_evaluates_intro_outro_and_boundaries() {
        let eval = |has_rule: bool, pos: i64, dur: i64, intro_dis: bool, outro_dis: bool| {
            let mut data = packet("SKIP_PROMPT");
            put_int(&mut data, i32::from(has_rule));
            data.extend(10_000_i64.to_be_bytes());
            data.extend(90_000_i64.to_be_bytes());
            data.extend(30_000_i64.to_be_bytes());
            put_int(&mut data, 1);
            data.extend(pos.to_be_bytes());
            data.extend(dur.to_be_bytes());
            put_int(&mut data, i32::from(intro_dis));
            put_int(&mut data, i32::from(outro_dis));
            media::run(731, &data).unwrap()
        };
        let mut r_intro = Reader(&eval(true, 15_000, 300_000, false, false));
        assert_eq!(
            (r_intro.int(), r_intro.long(), r_intro.long(), r_intro.int()),
            (Some(1), Some(90_000), Some(75_000), Some(1))
        );
        let mut r_outro = Reader(&eval(true, 275_000, 300_000, false, false));
        assert_eq!(
            (r_outro.int(), r_outro.long(), r_outro.long(), r_outro.int()),
            (Some(2), Some(299_500), Some(25_000), Some(1))
        );
        assert_eq!(
            Reader(&eval(true, 15_000, 300_000, true, false)).int(),
            Some(0)
        );
        assert_eq!(
            Reader(&eval(false, 15_000, 300_000, false, false)).int(),
            Some(0)
        );
        assert_eq!(
            Reader(&eval(true, 299_500, 300_000, false, false)).int(),
            Some(0)
        );
        assert_eq!(
            Reader(&eval(true, 15_000, 30_000, false, false)).int(),
            Some(0)
        );
    }

    #[test]
    fn queue_rules_match_repeat_shuffle_and_reject_invalid_modes() {
        let can = |cur: i32, count: i32, mode: &str, shuffle: bool| {
            let mut data = packet("QUEUE_CAN_ADVANCE");
            put_int(&mut data, cur);
            put_int(&mut data, count);
            put_text(&mut data, mode);
            put_int(&mut data, i32::from(shuffle));
            media::run(731, &data)
        };
        let next = |cur: i32, count: i32, mode: &str, shuffle: bool, rand: i32| {
            let mut data = packet("QUEUE_ADVANCE_INDEX");
            put_int(&mut data, cur);
            put_int(&mut data, count);
            put_text(&mut data, mode);
            put_int(&mut data, i32::from(shuffle));
            put_int(&mut data, rand);
            media::run(731, &data)
        };
        assert_eq!(can(0, 3, "ONE", true), Some(0_i32.to_be_bytes().to_vec()));
        assert_eq!(can(2, 3, "OFF", false), Some(0_i32.to_be_bytes().to_vec()));
        assert_eq!(can(2, 3, "ALL", false), Some(1_i32.to_be_bytes().to_vec()));
        assert_eq!(can(2, 3, "OFF", true), Some(1_i32.to_be_bytes().to_vec()));
        assert_eq!(can(0, 1, "ALL", true), Some(0_i32.to_be_bytes().to_vec()));
        assert_eq!(can(0, 3, "BAD", false), None);

        assert_eq!(
            next(1, 3, "OFF", false, 0),
            Some(2_i32.to_be_bytes().to_vec())
        );
        assert_eq!(
            next(2, 3, "ALL", false, 0),
            Some(0_i32.to_be_bytes().to_vec())
        );
        assert_eq!(
            next(2, 3, "OFF", false, 0),
            Some((-1_i32).to_be_bytes().to_vec())
        );
        assert_eq!(
            next(1, 3, "OFF", true, 1),
            Some(2_i32.to_be_bytes().to_vec())
        );
        assert_eq!(
            next(1, 3, "OFF", true, 0),
            Some(0_i32.to_be_bytes().to_vec())
        );
        assert_eq!(
            next(0, 3, "ONE", true, 0),
            Some((-1_i32).to_be_bytes().to_vec())
        );
        assert_eq!(
            next(0, 0, "ALL", false, 0),
            Some((-1_i32).to_be_bytes().to_vec())
        );
        assert_eq!(media::run(731, &packet("UNKNOWN")), None);
        let mut trailing = packet("QUEUE_CAN_ADVANCE");
        put_int(&mut trailing, 0);
        put_int(&mut trailing, 2);
        put_text(&mut trailing, "OFF");
        put_int(&mut trailing, 0);
        trailing.push(1);
        assert_eq!(media::run(731, &trailing), None);
    }

    #[test]
    fn audio_folder_and_track_entry_normalize_formats_and_prioritize_base_folders() {
        let norm = |raw: &str| {
            let mut data = packet("AUDIO_FOLDER_NORMALIZE");
            put_text(&mut data, raw);
            let out = media::run(731, &data).unwrap();
            let mut r = Reader(&out);
            let val = if r.int().unwrap() == 1 {
                Some(r.text().unwrap().to_owned())
            } else {
                None
            };
            r.finish().unwrap();
            val
        };
        assert_eq!(norm("本編/MP3"), Some("本編".to_owned()));
        assert_eq!(norm("SE有 / wav版 "), Some("SE有".to_owned()));
        assert_eq!(norm("MP3"), None);
        assert_eq!(norm("   /  "), None);
        assert_eq!(norm("SE有"), Some("SE有".to_owned()));

        let default_folder = |folders: &[&str]| {
            let mut data = packet("AUDIO_DEFAULT_FOLDER");
            put_int(&mut data, folders.len() as i32);
            for &f in folders {
                put_text(&mut data, f);
            }
            let out = media::run(731, &data).unwrap();
            let mut r = Reader(&out);
            let val = if r.int().unwrap() == 1 {
                Some(r.text().unwrap().to_owned())
            } else {
                None
            };
            r.finish().unwrap();
            val
        };
        assert_eq!(default_folder(&[]), None);
        assert_eq!(default_folder(&["SE有"]), None);
        assert_eq!(
            default_folder(&["SE有", "Main", "本編"]),
            Some("本編".to_owned())
        );
        assert_eq!(
            default_folder(&["Extra", "Bonus"]),
            Some("Extra".to_owned())
        );

        let mut entry = packet("AUDIO_TRACK_ENTRY");
        put_int(&mut entry, 2);
        put_text(&mut entry, " 本編/FLAC · Track 03 ");
        put_text(&mut entry, " flac ");
        let out = media::run(731, &entry).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.text(), Some("Track 03"));
        assert_eq!(r.int(), Some(1));
        assert_eq!(r.text(), Some("本編"));
        assert_eq!(r.text(), Some("FLAC"));
        r.finish().unwrap();

        let mut trailing_sep = packet("AUDIO_TRACK_ENTRY");
        put_int(&mut trailing_sep, 0);
        put_text(&mut trailing_sep, "SE有 ·   ");
        put_text(&mut trailing_sep, "mp3");
        let out = media::run(731, &trailing_sep).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.text(), Some("SE有 ·"));
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.text(), Some("MP3"));
        r.finish().unwrap();

        let mut blank = packet("AUDIO_TRACK_ENTRY");
        put_int(&mut blank, 0);
        put_text(&mut blank, "   ");
        put_text(&mut blank, "mp3");
        let out = media::run(731, &blank).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.text(), Some("音轨 1"));
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.text(), Some("MP3"));
        r.finish().unwrap();
    }

    #[test]
    fn audio_local_replacements_matches_exact_duplicate_and_rejects_ambiguous() {
        let call = |orig: &[(&str, &str)], local: &[(&str, &str, &str)]| {
            let mut data = packet("AUDIO_LOCAL_REPLACEMENTS");
            put_int(&mut data, orig.len() as i32);
            for &(l, q) in orig {
                put_text(&mut data, l);
                put_text(&mut data, q);
            }
            put_int(&mut data, local.len() as i32);
            for &(l, q, u) in local {
                put_text(&mut data, l);
                put_text(&mut data, q);
                put_text(&mut data, u);
            }
            let out = media::run(731, &data).unwrap();
            let mut r = Reader(&out);
            let count = r.count().unwrap();
            let pairs: Vec<(i32, i32)> = (0..count)
                .map(|_| (r.int().unwrap(), r.int().unwrap()))
                .collect();
            r.finish().unwrap();
            pairs
        };

        // Duration, subtitle tag, and extension stripped for identity matching.
        assert_eq!(
            call(
                &[
                    ("本編/MP3 · 01.mp3 [字幕] (12:34)", "mp3"),
                    ("SE有 · Dup (01:00)", "mp3"),
                    ("SE有 · Dup (02:00)", "mp3"),
                ],
                &[
                    ("本編 · 01", "mp3", "file:///01.mp3"),
                    ("SE有 · Dup", "mp3", "file:///d1.mp3"),
                    ("SE有 · Dup", "mp3", "file:///d2.mp3"),
                ],
            ),
            vec![(0, 0), (1, 1), (2, 2)]
        );

        // Exact label match takes precedence over order when urls are distinct.
        assert_eq!(
            call(
                &[("SE有 · A (02:00)", "mp3"), ("SE有 · A (01:00)", "mp3")],
                &[
                    ("SE有 · A (01:00)", "mp3", "file:///1.mp3"),
                    ("SE有 · A (02:00)", "mp3", "file:///2.mp3"),
                ],
            ),
            vec![(0, 1), (1, 0)]
        );

        // Count mismatch leaves group unreplaced.
        assert_eq!(
            call(
                &[("SE有 · Only", "mp3"), ("SE有 · Only", "mp3")],
                &[("SE有 · Only", "mp3", "file:///1.mp3")],
            ),
            vec![]
        );
    }

    #[test]
    fn progress_should_save_enforces_zero_guard_and_throttle() {
        let eval = |force: bool,
                    completed: bool,
                    pos: i64,
                    ready: bool,
                    seeked: bool,
                    has_resumed: bool,
                    resumed: i64,
                    frame: bool,
                    playing: bool,
                    same_key: bool,
                    last_done: bool,
                    last_pos: i64,
                    delta: i64| {
            let mut req = packet("PROGRESS_SHOULD_SAVE");
            put_int(&mut req, i32::from(force));
            put_int(&mut req, i32::from(completed));
            req.extend(pos.to_be_bytes());
            put_int(&mut req, i32::from(ready));
            put_int(&mut req, i32::from(seeked));
            put_int(&mut req, i32::from(has_resumed));
            req.extend(resumed.to_be_bytes());
            put_int(&mut req, i32::from(frame));
            put_int(&mut req, i32::from(playing));
            put_int(&mut req, i32::from(same_key));
            put_int(&mut req, i32::from(last_done));
            req.extend(last_pos.to_be_bytes());
            req.extend(delta.to_be_bytes());
            media::run(731, &req).map(|b| Reader(&b).int().unwrap() == 1)
        };
        assert_eq!(
            eval(false, false, 0, true, true, false, 0, true, true, false, false, 0, 5_000),
            Some(false)
        );
        assert_eq!(
            eval(true, false, 0, false, false, false, 0, false, false, false, false, 0, 5_000),
            Some(false)
        );
        assert_eq!(
            eval(true, false, 0, true, false, true, 12_000, false, false, false, false, 0, 5_000),
            Some(false)
        );
        assert_eq!(
            eval(true, false, 0, false, true, true, 12_000, false, false, false, false, 0, 5_000),
            Some(true)
        );
        assert_eq!(
            eval(
                false, false, 12_000, true, false, false, 0, true, true, true, false, 10_000, 5_000
            ),
            Some(false)
        );
        assert_eq!(
            eval(
                false, false, 15_000, true, false, false, 0, true, true, true, false, 10_000, 5_000
            ),
            Some(true)
        );
        assert_eq!(
            eval(
                true, false, 12_000, true, false, false, 0, true, true, true, false, 10_000, 5_000
            ),
            Some(true)
        );
        assert_eq!(
            eval(false, true, 0, false, false, false, 0, false, false, true, false, 0, 5_000),
            Some(true)
        );
        assert_eq!(
            eval(
                false,
                false,
                i64::MAX,
                true,
                false,
                false,
                0,
                true,
                true,
                true,
                false,
                i64::MIN,
                5_000
            ),
            Some(true)
        );

        let mut bad = packet("PROGRESS_SHOULD_SAVE");
        put_int(&mut bad, 2);
        assert_eq!(media::run(731, &bad), None);
    }
}
