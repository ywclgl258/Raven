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
        let h = height(quality);
        Some(Self {
            index,
            quality,
            label,
            source,
            height: if h == 0 { height(caption) } else { h },
            same: r.int()? != 0,
            tried: r.int()? != 0,
        })
    }
}

fn preferred(streams: &[Stream<'_>], want: &str) -> Option<i32> {
    let want = want.trim();
    if !want.is_empty() {
        if let Some(row) = streams
            .iter()
            .find(|s| s.quality.eq_ignore_ascii_case(want) || s.label.eq_ignore_ascii_case(want))
        {
            return Some(row.index);
        }
    }
    let limit = match height(want) {
        0 => 720,
        h => h,
    };
    let known = streams.iter().filter(|s| s.height > 0);
    known
        .clone()
        .filter(|s| s.height <= limit)
        .min_by_key(|s| -s.height)
        .or_else(|| known.min_by_key(|s| s.height))
        .or_else(|| streams.first())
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
                && (s.quality.eq_ignore_ascii_case(current.quality)
                    || s.label.eq_ignore_ascii_case(current.label))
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
        return None;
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
