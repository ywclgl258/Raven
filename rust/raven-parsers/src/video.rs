//! Shared parsing and filtering used by the video plugins.
use crate::wire::{indices, Reader};
use regex::Regex;
use std::collections::HashSet;
use std::sync::LazyLock;

mod metadata;
mod vtt;

macro_rules! pattern {
    ($s:literal) => {{
        static RE: LazyLock<Regex> =
            LazyLock::new(|| Regex::new($s).expect("constant video pattern"));
        &*RE
    }};
}

mod api;
mod catalog;
mod extra;
mod http;
mod javguru;
mod listings;
mod pages;
mod routes;
mod streams;
mod subtitles;

pub fn run(kind: i32, input: &[u8]) -> Option<Vec<u8>> {
    match kind {
        100 => Some(
            duration(std::str::from_utf8(input).ok()?)
                .unwrap_or(0)
                .to_be_bytes()
                .to_vec(),
        ),
        101 => Some(
            count(std::str::from_utf8(input).ok()?)
                .unwrap_or(-1)
                .to_be_bytes()
                .to_vec(),
        ),
        102 => Some(
            stars(std::str::from_utf8(input).ok()?)
                .unwrap_or(-1.0)
                .to_be_bytes()
                .to_vec(),
        ),
        103 | 104 => Some(
            height(std::str::from_utf8(input).ok()?, kind == 104)
                .to_be_bytes()
                .to_vec(),
        ),
        105 => filter_legacy(Reader(input)),
        106 => {
            let mut reader = Reader(input);
            let names = reader.strings()?;
            reader.finish()?;
            let mut seen = HashSet::new();
            Some(indices(
                (0..names.len()).filter(|&i| seen.insert(names[i])).take(5),
            ))
        }
        107 => Some(vtt::parse(std::str::from_utf8(input).ok()?)),
        108 => metadata::parse(input),
        109 => streams::episode(Reader(input)),
        110 => streams::missav(Reader(input)),
        111 => streams::definitions(input),
        112 => Some(streams::flashvars(std::str::from_utf8(input).ok()?)),
        113..=123 => pages::recognize(kind, std::str::from_utf8(input).ok()?)
            .map(|valid| i32::from(valid).to_be_bytes().to_vec()),
        124 => pages::last_page(Reader(input)),
        125 | 126 => streams::ranked(kind, Reader(input)),
        127 => catalog::rouvideo(std::str::from_utf8(input).ok()?),
        128 => Some(catalog::archive(std::str::from_utf8(input).ok()?)),
        129 => catalog::huazi(Reader(input)),
        130 => catalog::public_videos(Reader(input)),
        131 => pages::cospie(Reader(input)),
        132 => pages::javmenu(Reader(input)),
        133 => catalog::mxfuns(Reader(input)),
        138 => listings::public_page::mx_player(Reader(input)),
        134 | 135 | 139 | 198 => {
            listings::public_page::parse(kind, std::str::from_utf8(input).ok()?)
        }
        140 => subtitles::lyrics(std::str::from_utf8(input).ok()?),
        141 => subtitles::index(Reader(input)),
        142..=146 => listings::directory::parse(kind, Reader(input)),
        147 => api::recombee(Reader(input)),
        148 => api::iwara_comments(Reader(input)),
        149 => filter(Reader(input)),
        150..=153 => listings::parse(kind, std::str::from_utf8(input).ok()?),
        154..=168 => routes::resolve(kind, Reader(input)),
        169 => listings::missav_detail(std::str::from_utf8(input).ok()?),
        136 | 170..=175 => listings::browse(kind, std::str::from_utf8(input).ok()?),
        176 => api::huazi(input),
        177 | 178 => api::iwara(input, kind == 178),
        179 | 180 => api::validated_cards(kind, Reader(input)),
        137 | 181..=184 | 187 | 197 | 199 => {
            listings::detail(kind, std::str::from_utf8(input).ok()?)
        }
        185 => listings::mx_series(std::str::from_utf8(input).ok()?),
        186 | 420 => api::huazi_series(input, kind == 420),
        421 => streams::episode_window(Reader(input)),
        422 => api::huazi_playback_request(Reader(input)),
        423 => api::huazi_playback(input),
        424 => http::response(Reader(input)),
        425 => http::origins(Reader(input)),
        426 => javguru::redirect(Reader(input)),
        427 => extra::r34v(std::str::from_utf8(input).ok()?),
        428 => extra::rouvideo(std::str::from_utf8(input).ok()?),
        429 => extra::snippet(Reader(input)),
        188 | 189 => api::iwara_detail(Reader(input), kind == 189),
        190 | 191 => listings::albums::cospie(std::str::from_utf8(input).ok()?, kind == 191),
        192 | 193 => listings::albums::leak(Reader(input), kind == 193),
        194..=196 => listings::player::parse(kind, std::str::from_utf8(input).ok()?),
        _ => None,
    }
}

fn duration(s: &str) -> Option<i32> {
    if let Ok(n) = s.parse::<i32>() {
        return (n > 0).then_some(n);
    }
    let result = if let Some(c) = pattern!(r"^([0-9]+):([0-9]{2})(?::([0-9]{2}))?$").captures(s) {
        let first = c[1].parse::<i32>().ok()?;
        let second = c[2].parse::<i32>().ok()?;
        if let Some(last) = c.get(3) {
            first
                .checked_mul(3600)?
                .checked_add(second * 60 + last.as_str().parse::<i32>().ok()?)?
        } else {
            first.checked_mul(60)?.checked_add(second)?
        }
    } else {
        let c = if s.starts_with(['P', 'p']) {
            pattern!(r"(?i)^PT(?:([0-9]+)H)?(?:([0-9]+)M)?(?:([0-9]+)S)?$").captures(s)?
        } else {
            pattern!(r"^(?:([0-9]+)\s*(?:小時|小时|時|时))?(?:([0-9]+)\s*分)?(?:([0-9]+)\s*秒)?$")
                .captures(s)?
        };
        let unit = |i| {
            c.get(i)
                .and_then(|n| n.as_str().parse::<i32>().ok())
                .unwrap_or_default()
        };
        unit(1)
            .checked_mul(3600)?
            .checked_add(unit(2).checked_mul(60)?)?
            .checked_add(unit(3))?
    };
    (result > 0).then_some(result)
}

fn count(s: &str) -> Option<i64> {
    let c = pattern!(r"([0-9,]+(?:\.[0-9]+)?)\s*([kKmMbB萬万千])?").captures(s)?;
    let n = c[1].replace(',', "").parse::<f64>().ok()?;
    let factor = match c.get(2).map(|v| v.as_str()) {
        Some("k" | "K" | "千") => 1000.0,
        Some("萬" | "万") => 10000.0,
        Some("m" | "M") => 1_000_000.0,
        Some("b" | "B") => 1_000_000_000.0,
        _ => 1.0,
    };
    Some((n * factor).round() as i64)
}

fn stars(s: &str) -> Option<f32> {
    let c = pattern!(r"(?i)^(?:评分\s*)?(?:Average:\s*)?([0-9]+(?:\.[0-9]+)?)\s*(%|/\s*5|★|星)?$")
        .captures(s)?;
    let mut n = c[1].parse::<f32>().ok()?;
    if c.get(2).is_some_and(|unit| unit.as_str() == "%") {
        n /= 20.0;
    }
    (0.0..=5.0).contains(&n).then_some(n)
}

fn height(label: &str, allow_bare: bool) -> i32 {
    let clean = label.split(['?', '#']).next().unwrap_or("").trim();
    if pattern!(r"(?i)\b(4k|uhd)\b").is_match(clean) {
        return 2160;
    }
    if pattern!(r"(?i)\b(2k|qhd)\b").is_match(clean) {
        return 1440;
    }
    let pixels = |s: &str| s.parse::<i32>().ok().filter(|v| (144..=4320).contains(v));
    if let Some(n) = pattern!(r"([0-9]{3,4})\s*[pP]")
        .captures(clean)
        .and_then(|c| pixels(&c[1]))
    {
        return n;
    }
    if let Some(n) = pattern!(r"([0-9]{3,4})\s*[xX×]\s*([0-9]{3,4})")
        .captures(clean)
        .and_then(|c| pixels(&c[2]).or_else(|| pixels(&c[1])))
    {
        return n;
    }
    if allow_bare {
        pattern!(r"[0-9]{3,4}")
            .find(label)
            .and_then(|m| pixels(m.as_str()))
            .unwrap_or_default()
    } else {
        0
    }
}

// Prior site packages supplied precomputed epoch days in operation 105.
fn filter_legacy(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let (min, max, stars) = (r.int()?, r.int()?, r.int()? as f32);
    let (from, to) = (r.long()?, r.long()?);
    let mut keep = Vec::new();
    for i in 0..r.count()? {
        let (duration, rating, day) = (r.int()?, f32::from_bits(r.int()? as u32), r.long()?);
        if passes_limits(min, max, stars, duration, rating) && (from..=to).contains(&day) {
            keep.push(i);
        }
    }
    r.finish()?;
    Some(indices(keep))
}

fn passes_limits(min: i32, max: i32, stars: f32, duration: i32, rating: f32) -> bool {
    (min <= 0 || duration >= min)
        && (max <= 0 || (1..=max).contains(&duration))
        && (stars <= 0.0 || rating >= stars)
}

fn filter(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let (min, max, stars) = (r.int()?, r.int()?, r.int()? as f32);
    let now = r.long()?;
    let (start, end) = (r.text()?, r.text()?);
    let labels = !start.is_empty() || !end.is_empty();
    // Only an exact ISO date is valid as a filter boundary. Display labels
    // may also be relative, localised or include an upload timestamp.
    let boundary = |raw: &str| {
        let iso = raw.trim();
        pattern!(r"^[0-9]{4}-[0-9]{1,2}-[0-9]{1,2}$")
            .is_match(iso)
            .then(|| crate::browse::day(iso, now))
            .flatten()
    };
    let unicode_digits = pattern!(r"[\p{Nd}&&[^\x00-\x7f]]");
    if unicode_digits.is_match(start) || unicode_digits.is_match(end) {
        return None;
    }
    let range = match (boundary(start), boundary(end)) {
        (Some(a), Some(b)) => Some(a.min(b)..=a.max(b)),
        (Some(a), None) => Some(a..=i64::MAX),
        (None, Some(b)) => Some(i64::MIN..=b),
        (None, None) => None,
    };
    let mut keep = Vec::new();
    for i in 0..r.count()? {
        let (duration, rating) = (r.int()?, f32::from_bits(r.int()? as u32));
        let label = if labels { r.text()? } else { "" };
        if passes_limits(min, max, stars, duration, rating) {
            if let Some(range) = &range {
                if unicode_digits.is_match(label) {
                    return None;
                }
                if !crate::browse::day(label.trim(), now).is_some_and(|day| range.contains(&day)) {
                    continue;
                }
            }
            keep.push(i);
        }
    }
    r.finish()?;
    Some(indices(keep))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::put_int;
    #[test]
    fn video_fields() {
        assert_eq!(duration("PT1h15M"), Some(4500));
        assert_eq!(duration("3:01:02"), Some(10862));
        assert_eq!(duration("10分02秒"), Some(602));
        assert_eq!(duration("00:00"), None);
        assert_eq!(count("1.23万次"), Some(12300));
        assert_eq!(count("1,232,888"), Some(1232888));
        assert_eq!(stars("92%"), Some(4.6));
        assert_eq!(stars("6★"), None);
        assert_eq!(height("9100-1080p.mp4", false), 1080);
        assert_eq!(height("9001.mp4?expires=1760", false), 0);
        assert_eq!(height("clip.2K.mov", false), 1440);
        assert_eq!(height("1920×1080", true), 1080);
        assert_eq!(height("1080", true), 1080);
    }
    #[test]
    fn legacy_filters_keep_fixed_width_dates() {
        let mut data = Vec::new();
        for i in [20, 100, 3] {
            put_int(&mut data, i);
        }
        data.extend_from_slice(&1i64.to_be_bytes());
        data.extend_from_slice(&9i64.to_be_bytes());
        put_int(&mut data, 4);
        for (duration, rating, day) in [(20, 3f32, 9i64), (100, 5.0, 1), (110, 5.0, 0), (0, 4.0, 4)]
        {
            put_int(&mut data, duration);
            data.extend_from_slice(&rating.to_be_bytes());
            data.extend_from_slice(&day.to_be_bytes());
        }
        assert_eq!(run(105, &data), Some(indices([0, 1])));
        data.pop();
        assert!(run(105, &data).is_none());
    }

    #[test]
    fn duration_rating_and_day_filters() {
        let mut data = Vec::new();
        for i in [20, 100, 3] {
            put_int(&mut data, i);
        }
        data.extend_from_slice(&9i64.to_be_bytes());
        crate::put_text(&mut data, "1970-01-10");
        crate::put_text(&mut data, "1970-01-02");
        put_int(&mut data, 7);
        for (duration, rating, label) in [
            (20, 3f32, "今天"),
            (100, 5.0, "Jan 2, 1970"),
            (110, 5.0, "1970.01.06"),
            (0, 4.0, "昨日"),
            (100, 2.5, "今天"),
            (90, 5.0, "1970年2月30日"),
            (70, 5.0, ""),
        ] {
            put_int(&mut data, duration);
            data.extend_from_slice(&rating.to_be_bytes());
            crate::put_text(&mut data, label);
        }
        assert_eq!(run(149, &data), Some(indices([0, 1])));
        data.pop();
        assert!(run(149, &data).is_none());
    }
}
