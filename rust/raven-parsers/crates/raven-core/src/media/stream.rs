//! Select a stream from metadata only. Signed stream URLs remain on Android.
use crate::wire::Reader;
use regex::Regex;
use std::sync::LazyLock;

fn height(text: &str) -> i32 {
    static UHD: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"(?i)\b(4k|uhd)\b").unwrap());
    static QHD: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"(?i)\b(2k|qhd)\b").unwrap());
    static P: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"(?i)(?:^|[^0-9])([0-9]{3,4})\s*p\b").unwrap());
    static DIGITS: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"(?:^|[^0-9])([0-9]{3,4})(?:$|[^0-9])").unwrap());
    if text.is_empty() {
        return 0;
    }
    if UHD.is_match(text) {
        return 2160;
    }
    if QHD.is_match(text) {
        return 1440;
    }
    for re in [&*P, &*DIGITS] {
        if let Some(c) = re.captures(text) {
            let n = c[1].parse::<i32>().unwrap_or_default();
            if (144..=4320).contains(&n) {
                return n;
            }
        }
    }
    0
}

fn matches_label(value: &str, other: &str) -> bool {
    if value.is_ascii() && other.is_ascii() {
        value.eq_ignore_ascii_case(other)
    } else {
        crate::search::fold(value) == crate::search::fold(other)
    }
}

const BITRATES: [(i32, i32); 8] = [
    (144, 200),
    (240, 450),
    (360, 800),
    (480, 1200),
    (720, 2500),
    (1080, 4500),
    (1440, 9000),
    (2160, 18000),
];

fn budget(kbps: i32) -> i32 {
    (f64::from(kbps.max(0)) * 0.7) as i32
}

fn resolution(quality: &str, caption: &str) -> i32 {
    match height(quality) {
        0 => height(caption),
        h => h,
    }
}

fn required(r: &mut Reader<'_>) -> Option<i32> {
    let bps = r.long()?;
    let quality = r.text()?;
    let caption = r.text()?;
    if bps > 0 {
        return Some((bps / 1000).clamp(1, i64::from(i32::MAX)) as i32);
    }
    let resolution = resolution(quality, caption);
    Some(
        BITRATES
            .iter()
            .rev()
            .find(|(h, _)| *h <= resolution)
            .map_or(2500, |(_, rate)| *rate),
    )
}

// The player owns the three Media3 configurations. A high-rate stream keeps
// its large buffer even on a slow link. It must not silently change quality.
fn profile(kbps: i32, link: i32) -> i32 {
    if kbps >= 4200 {
        2
    } else if kbps >= 2000 && (link <= 0 || budget(link) >= kbps) {
        1
    } else {
        0
    }
}

fn measure(action: &str, r: &mut Reader<'_>) -> Option<i32> {
    Some(match action {
        "height" => height(r.text()?),
        "resolution" => resolution(r.text()?, r.text()?),
        "required" => required(r)?,
        "budget" => budget(r.int()?),
        "estimate" => {
            let sample = r.int()?;
            let probe = r.int()?;
            if sample > 0 {
                sample
            } else {
                probe.max(0)
            }
        }
        "recommend" => {
            let limit = budget(r.int()?);
            BITRATES
                .iter()
                .rev()
                .find(|(_, kbps)| *kbps <= limit)
                .map_or(0, |(h, _)| *h)
        }
        "memory" => {
            let mib = match r.int()? {
                ..=192 => 32,
                193..=384 => 48,
                _ => 64,
            };
            mib * 1024 * 1024
        }
        "profile" => profile(r.int()?, r.int()?),
        "streamProfile" => profile(required(r)?, r.int()?),
        _ => return None,
    })
}

// The host retains the request object and compares stream identity locally.
// Only epochs, ownership and state flags cross the bridge.
pub(super) fn refresh(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    use super::flag;
    let decision = match r.text()? {
        "BEGIN" => {
            let generation = r.long()?;
            let requested = r.long()?;
            let offline = flag(r)?;
            let local = flag(r)?;
            let used = flag(r)?;
            let has_stream = flag(r)?;
            if requested == generation && has_stream && !offline && !local && !used {
                "RESERVE"
            } else {
                "IGNORE"
            }
        }
        "FINISH" => {
            let generation = r.long()?;
            let requested = r.long()?;
            let owned = flag(r)?;
            let same_site = flag(r)?;
            let same_media = flag(r)?;
            let same_stream = flag(r)?;
            let cancelled = flag(r)?;
            let has_result = flag(r)?;
            if !owned || requested != generation || !same_site || !same_media {
                "IGNORE"
            } else if cancelled || !same_stream {
                "RELEASE"
            } else if has_result {
                "APPLY"
            } else {
                "CONSUME"
            }
        }
        "INVALIDATE" => {
            let pending = flag(r)?;
            let used = flag(r)?;
            if used && !pending {
                "CONSUME"
            } else {
                "RELEASE"
            }
        }
        _ => return None,
    };
    let mut result = Vec::new();
    crate::put_text(&mut result, decision);
    Some(result)
}

struct Stream<'a> {
    index: i32,
    quality: &'a str,
    label: &'a str,
    source: &'a str,
    height: i32,
    same: bool,
    tried: bool,
}
impl<'a> Stream<'a> {
    fn read(r: &mut Reader<'a>, index: i32) -> Option<Self> {
        let quality = r.text()?;
        let label = r.text()?;
        let caption = r.text()?;
        let source = r.text()?;
        Some(Self {
            index,
            quality,
            label,
            source,
            height: resolution(quality, caption),
            same: super::flag(r)?,
            tried: super::flag(r)?,
        })
    }
}

fn preferred(streams: &[Stream<'_>], want: &str) -> Option<i32> {
    let want = want.trim();
    if !want.is_empty() {
        if let Some(row) = streams
            .iter()
            .find(|s| matches_label(s.quality, want) || matches_label(s.label, want))
        {
            return Some(row.index);
        }
    }
    let limit = match height(want) {
        0 => 720,
        h => h,
    };
    raven_navigation::stream::select(
        streams,
        |s| s.height.max(0) as u32,
        raven_navigation::stream::Quality::AtMost(limit as u32),
    )
    .map(|s| s.index)
}
fn select(
    action: &str,
    want: &str,
    current: &Stream<'_>,
    mut streams: Vec<Stream<'_>>,
) -> Option<i32> {
    if action == "preferred" {
        return preferred(&streams, want);
    }
    if action == "refresh" {
        if !current.source.is_empty() && streams.iter().any(|s| s.source == current.source) {
            streams.retain(|s| s.source == current.source)
        }
        if let Some(row) = streams.iter().find(|s| {
            s.same
                && (matches_label(s.quality, current.quality)
                    || matches_label(s.label, current.label))
        }) {
            return Some(row.index);
        }
        let key = if current.quality.trim().is_empty() {
            current.label
        } else {
            current.quality
        };
        return preferred(&streams, key);
    }
    if action != "lower" {
        streams.retain(|s| !s.same && !s.tried)
    }
    let same = || {
        streams
            .iter()
            .find(|s| current.height > 0 && s.height == current.height)
    };
    let lower = || {
        streams
            .iter()
            .filter(|s| s.height > 0 && s.height < current.height)
            .min_by_key(|s| -s.height)
    };
    match action {
        "lower" | "lowerFallback" => lower(),
        "same" => same(),
        "compatible" => same()
            .or_else(lower)
            .or_else(|| {
                streams
                    .iter()
                    .filter(|s| (1..=1080).contains(&s.height))
                    .min_by_key(|s| -s.height)
            })
            .or_else(|| streams.first()),
        _ => None,
    }
    .map(|s| s.index)
}

pub(super) fn run(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let action = r.text()?;
    if !matches!(
        action,
        "preferred" | "refresh" | "lower" | "same" | "compatible" | "lowerFallback"
    ) {
        return Some(measure(action, r)?.to_be_bytes().to_vec());
    }
    let want = r.text()?;
    let current = Stream::read(r, -1)?;
    let count = r.count()?;
    if count > r.0.len() / 24 {
        return None;
    }
    let rows = (0..count)
        .map(|i| Stream::read(r, i as i32))
        .collect::<Option<Vec<_>>>()?;
    Some(
        select(action, want, &current, rows)
            .unwrap_or(-1)
            .to_be_bytes()
            .to_vec(),
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn metric_packets_match_buffer_and_bitrate_boundaries() {
        use crate::{media::run, put_text};
        let read = |data: &[u8]| i32::from_be_bytes(run(705, data).unwrap().try_into().unwrap());
        for (rate, link, expected) in [
            (1999, 0, 0),
            (2000, 2857, 0),
            (2000, 2858, 1),
            (4199, 0, 1),
            (4200, 1, 2),
        ] {
            let mut data = Vec::new();
            put_text(&mut data, "profile");
            crate::put_int(&mut data, rate);
            crate::put_int(&mut data, link);
            assert_eq!(read(&data), expected);
            data.pop();
            assert!(run(705, &data).is_none());
        }
        for (bps, quality, caption, expected) in [
            (0_i64, "auto", "UHD", 18000),
            (0, "HD", "?", 2500),
            (0, "720p", "1080p", 2500),
            (1, "4K", "", 1),
            (i64::MAX, "", "", i32::MAX),
        ] {
            let mut data = Vec::new();
            put_text(&mut data, "required");
            data.extend(bps.to_be_bytes());
            put_text(&mut data, quality);
            put_text(&mut data, caption);
            assert_eq!(read(&data), expected);
        }
    }

    #[test]
    fn refresh_completion_cannot_steal_a_new_reservation() {
        use crate::{media::run, put_int, put_text};
        let finish = |generation: i64, facts: [i32; 6]| {
            let mut data = Vec::new();
            put_text(&mut data, "FINISH");
            data.extend(generation.to_be_bytes());
            data.extend(7_i64.to_be_bytes());
            for value in facts {
                put_int(&mut data, value);
            }
            let result = run(730, &data)?;
            data.push(0);
            assert!(run(730, &data).is_none());
            let mut r = Reader(&result);
            let action = r.text()?.to_owned();
            r.finish()?;
            Some(action)
        };
        let valid = [1, 1, 1, 1, 0, 1];
        assert_eq!(finish(7, valid).as_deref(), Some("APPLY"));
        assert_eq!(finish(8, valid).as_deref(), Some("IGNORE"));
        for (index, action) in [
            "IGNORE", "IGNORE", "IGNORE", "RELEASE", "RELEASE", "CONSUME",
        ]
        .into_iter()
        .enumerate()
        {
            let mut facts = valid;
            facts[index] ^= 1;
            assert_eq!(finish(7, facts).as_deref(), Some(action));
            facts[index] = 2;
            assert!(finish(7, facts).is_none());
        }
    }

    #[test]
    fn refresh_is_reserved_only_for_the_current_online_stream() {
        use crate::{media::run, put_int, put_text};
        for bits in 0..32 {
            let mut data = Vec::new();
            put_text(&mut data, "BEGIN");
            data.extend(9_i64.to_be_bytes());
            data.extend((9_i64 + (bits >> 4) as i64).to_be_bytes());
            for index in 0..4 {
                put_int(&mut data, (bits >> index) & 1);
            }
            let result = run(730, &data).unwrap();
            let mut r = Reader(&result);
            assert_eq!(r.text(), Some(if bits == 8 { "RESERVE" } else { "IGNORE" }));
            r.finish().unwrap();
        }
    }

    #[test]
    fn preference_still_matches_labels_before_applying_the_ceiling() {
        let rows = [
            item(7, "360p", "a"),
            item(5, "720p", "b"),
            item(3, "1080p", "a"),
        ];
        assert_eq!(preferred(&rows, "auto"), Some(5));
        assert_eq!(preferred(&rows, "1080p"), Some(3));
        assert_eq!(preferred(&rows, "240p"), Some(7));
        let rows = [item(8, "auto", "a"), item(9, "720p", "b")];
        assert_eq!(preferred(&rows, "auto"), Some(8));
    }

    #[test]
    fn refresh_preserves_available_source_then_reselects_when_it_disappears() {
        // Source names are opaque. The host decides which rows are eligible.
        let current = item(-1, "1080p", "local");
        let rows = vec![item(0, "1080p", "remote"), item(1, "720p", "local")];
        assert_eq!(select("refresh", "", &current, rows), Some(1));
        let rows = vec![item(0, "4K", "remote"), item(1, "720p", "remote")];
        assert_eq!(select("refresh", "", &current, rows), Some(1));
        assert_eq!(select("refresh", "", &current, vec![]), None);
        let rows = vec![item(0, "1080p", "a"), item(1, "480p", "b")];
        assert_eq!(select("preferred", "", &current, rows), Some(1));
    }

    #[test]
    fn failover_excludes_current_and_interrupted_attempts_until_exhausted() {
        let current = item(-1, "1080p", "a");
        let rows = |attempts: usize| {
            let mut rows = vec![
                item(0, "1080p", "a"),
                item(1, "1080p", "b"),
                item(2, "480p", "c"),
                item(3, "720p", "d"),
            ];
            rows[0].same = true;
            for index in [1, 3, 2].into_iter().take(attempts) {
                rows[index].tried = true;
            }
            rows
        };
        assert_eq!(select("same", "", &current, rows(0)), Some(1));
        assert_eq!(select("same", "", &current, rows(1)), None);
        assert_eq!(select("lowerFallback", "", &current, rows(1)), Some(3));
        assert_eq!(select("compatible", "", &current, rows(2)), Some(2));
        for action in ["same", "lowerFallback", "compatible"] {
            assert_eq!(select(action, "", &current, rows(3)), None);
        }
    }

    fn item(index: i32, quality: &'static str, source: &'static str) -> Stream<'static> {
        Stream {
            index,
            quality,
            label: "",
            source,
            height: height(quality),
            same: false,
            tried: false,
        }
    }
    #[test]
    fn preserves_source_and_first_equal_tier_on_refresh() {
        let rows = vec![
            item(0, "720p", "a"),
            item(1, "720P", "b"),
            item(2, "720p", "b"),
        ];
        assert_eq!(select("refresh", "", &item(-1, "720p", "b"), rows), Some(1));
        assert_eq!(height("2560x1440 p"), 1440);
        assert_eq!(height("4K UHD"), 2160);
        assert_eq!(height("a17200"), 0);
    }
    #[test]
    fn no_silent_downgrade_and_no_repeat() {
        let mut rows = vec![
            item(0, "HD 2K", ""),
            item(1, "1080p", ""),
            item(2, "480p", ""),
        ];
        rows[0].same = true;
        rows[1].tried = true;
        let current = item(-1, "1440p", "");
        assert_eq!(select("compatible", "", &current, rows), Some(2));
        assert_eq!(
            select("same", "", &current, vec![item(0, "720p", "")]),
            None
        );
    }
}
