use crate::wire::{indices, Reader};
use regex::Regex;
use std::cmp::Reverse;
use std::sync::LazyLock;

fn key(raw: &str) -> Option<i64> {
    static RE: LazyLock<Regex> = LazyLock::new(|| {
        Regex::new(r"([0-9]{4})[-/.]([0-9]{1,2})[-/.]([0-9]{1,2})(?:[T\s]([0-9]{1,2}):([0-9]{2}))?")
            .unwrap()
    });
    let fields = RE.captures(raw)?;
    let mut value = fields[1].parse::<i64>().ok()?;
    for (index, lo, hi) in [(2, 1, 12), (3, 1, 31), (4, 0, 23), (5, 0, 59)] {
        let n = fields
            .get(index)
            .and_then(|s| s.as_str().parse::<i64>().ok())
            .unwrap_or(0);
        value = value * 100 + n.clamp(lo, hi);
    }
    Some(value)
}

// A period-specific sort uses the site's filtered result set. Equal keys retain server order
// except for oldest-first, which starts with the reversed page.
fn sort(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let sort = r.text()?;
    let mut rows = Vec::new();
    for i in 0..r.count()? {
        let keys = match sort {
            "NEWEST" | "OLDEST" => {
                let date = key(r.text()?);
                [
                    if sort == "OLDEST" {
                        date.map(|d| -d)
                    } else {
                        date
                    },
                    None,
                    None,
                ]
            }
            "VIEWS" | "VIEWS_TODAY" | "VIEWS_WEEK" | "VIEWS_MONTH" => [value(&mut r)?, None, None],
            "LIKES" | "RATING" | "POPULAR" => {
                let views = value(&mut r)?;
                let likes = value(&mut r)?;
                let rating = value(&mut r)?.map(|bits| {
                    let v = bits as i32;
                    (v ^ (((v >> 31) as u32 >> 1) as i32)) as i64
                });
                match sort {
                    "LIKES" => [likes, rating, None],
                    "RATING" => [rating, likes, None],
                    _ if views.is_none() && likes.is_none() && rating.is_none() => [None; 3],
                    _ => [
                        Some(views.unwrap_or(i64::MIN)),
                        Some(likes.unwrap_or(i64::MIN)),
                        rating,
                    ],
                }
            }
            "DURATION" => [value(&mut r)?, value(&mut r)?, None],
            _ => return None,
        };
        rows.push((Reverse(keys), i));
    }
    r.finish()?;
    if sort == "OLDEST" {
        rows.reverse();
    }
    rows.sort_by_key(|r| r.0);
    Some(indices(rows.into_iter().map(|(_, i)| i)))
}

fn value(r: &mut Reader<'_>) -> Option<Option<i64>> {
    match r.int()? {
        0 => Some(None),
        1 => Some(Some(r.long()?)),
        _ => None,
    }
}

fn epoch(y: i64, m: i64, d: i64) -> Option<i64> {
    if !(1970..=2100).contains(&y) || !(1..=12).contains(&m) {
        return None;
    }
    let leaps = |year: i64| year / 4 - year / 100 + year / 400;
    let leap = leaps(y) - leaps(y - 1);
    let days = [31, 28 + leap, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31];
    let month = (m - 1) as usize;
    if !(1..=days[month]).contains(&d) {
        return None;
    }
    Some((y - 1970) * 365 + leaps(y - 1) - leaps(1969) + days[..month].iter().sum::<i64>() + d - 1)
}

fn month(text: &str) -> Option<i64> {
    match text.to_ascii_lowercase().as_str() {
        "jan" | "january" => Some(1),
        "feb" | "february" => Some(2),
        "mar" | "march" => Some(3),
        "apr" | "april" => Some(4),
        "may" => Some(5),
        "jun" | "june" => Some(6),
        "jul" | "july" => Some(7),
        "aug" | "august" => Some(8),
        "sep" | "sept" | "september" => Some(9),
        "oct" | "october" => Some(10),
        "nov" | "november" => Some(11),
        "dec" | "december" => Some(12),
        _ => None,
    }
}

pub(crate) fn day(raw: &str, now: i64) -> Option<i64> {
    static YMD: LazyLock<Regex> = LazyLock::new(|| {
        Regex::new(r"([0-9]{4})[-/.年]([0-9]{1,2})[-/.月]([0-9]{1,2})日?").unwrap()
    });
    static MDY: LazyLock<Regex> = LazyLock::new(|| {
        Regex::new(r"(?:^|[^0-9])([0-9]{1,2})/([0-9]{1,2})/([0-9]{4})(?:$|[^0-9])").unwrap()
    });
    static EN: LazyLock<[Regex; 2]> = LazyLock::new(|| {
        [
            r"\b([A-Za-z]{3,9})\.?\s+([0-9]{1,2}),?\s+([0-9]{4})\b",
            r"\b([0-9]{1,2})\s+([A-Za-z]{3,9})\.?\s+([0-9]{4})\b",
        ]
        .map(|s| Regex::new(s).unwrap())
    });
    static RELATIVE: LazyLock<Regex> = LazyLock::new(|| {
        Regex::new(
        r"(?i)([0-9]+)\s*(?:(seconds?|secs?|minutes?|mins?|hours?|hrs?|秒|分钟|小时|時)|(days?|d|天|日)|(weeks?|w|周|星期|禮拜|礼拜)|(months?|mos?|个月|個月|月)|(years?|yrs?|年))"
    ).unwrap()
    });
    if let Some(c) = YMD.captures(raw) {
        return epoch(c[1].parse().ok()?, c[2].parse().ok()?, c[3].parse().ok()?);
    }
    if let Some(c) = MDY.captures(raw) {
        let (a, b) = (c[1].parse().ok()?, c[2].parse().ok()?);
        let (m, d) = if (1..=12).contains(&a) {
            (a, b)
        } else {
            (b, a)
        };
        if let Some(day) = epoch(c[3].parse().ok()?, m, d) {
            return Some(day);
        }
    }
    for (index, re) in EN.iter().enumerate() {
        if let Some(c) = re.captures(raw) {
            if let Some(m) = month(&c[1 + index]) {
                if let Some(day) = epoch(c[3].parse().ok()?, m, c[2 - index].parse().ok()?) {
                    return Some(day);
                }
            }
        }
    }
    let lower = raw.to_ascii_lowercase();
    if ["today", "just now", "今天", "刚刚"]
        .iter()
        .any(|w| lower.contains(w))
    {
        return Some(now);
    }
    if ["yesterday", "昨天", "昨日"]
        .iter()
        .any(|w| lower.contains(w))
    {
        return Some(now.wrapping_sub(1));
    }
    let c = RELATIVE.captures(raw)?;
    let n: i64 = c[1].parse().ok()?;
    let factor = [0, 1, 7, 30, 365]
        .iter()
        .enumerate()
        .find(|(i, _)| c.get(2 + i).is_some())?
        .1;
    Some(now.wrapping_sub(n.wrapping_mul(*factor)))
}

fn filter(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let now = r.long()?;
    let from = r.long()?;
    let to = r.long()?;
    let mut selected = Vec::new();
    for index in 0..r.count()? {
        if day(r.text()?, now).is_some_and(|day| (from..=to).contains(&day)) {
            selected.push(index);
        }
    }
    r.finish()?;
    Some(indices(selected))
}

pub fn run(kind: i32, data: &[u8]) -> Option<Vec<u8>> {
    match kind {
        16 => sort(Reader(data)),
        17 => filter(Reader(data)),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::put_text;

    #[test]
    fn preserves_calendar_formats_invalid_dates_and_relative_labels() {
        let anchor = epoch(2026, 5, 15).unwrap();
        assert_eq!(epoch(1970, 1, 1), Some(0));
        assert_eq!(epoch(2000, 2, 29), Some(11016));
        assert_eq!(epoch(2100, 2, 29), None);
        for label in [
            "2026-05-15T10:00",
            "2026年5月15日",
            "5/15/2026",
            "15/05/2026",
            "May 15, 2026",
            "15 May 2026",
            "今天",
            "10 hours ago",
        ] {
            assert_eq!(day(label, anchor), Some(anchor));
        }
        assert_eq!(day("2025年2月29日", anchor), None);
        assert_eq!(day("2 weeks ago", anchor), Some(anchor - 14));
        assert_eq!(day("1个月前", anchor), Some(anchor - 30));
    }

    #[test]
    fn oldest_reverses_ties_and_puts_missing_dates_last() {
        let mut buf = Vec::new();
        put_text(&mut buf, "OLDEST");
        buf.extend(5i32.to_be_bytes());
        for text in ["?", "2026-1-1", "2025/01/01", "2026-1-1", ""] {
            put_text(&mut buf, text);
        }
        assert_eq!(run(16, &buf), Some(indices([2, 3, 1, 4, 0])));
    }
}
