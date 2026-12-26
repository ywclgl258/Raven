use crate::put_int;
use regex::{Captures, Regex};
use std::sync::LazyLock;

macro_rules! re {
    ($s:literal) => {{
        static RE: LazyLock<Regex> =
            LazyLock::new(|| Regex::new($s).expect("constant time pattern"));
        &*RE
    }};
}

// Supported years start after the Gregorian cutover and end before the next leap century.
fn date(year: i64, month: usize, day: i64) -> Option<i64> {
    if !(1970..=2100).contains(&year) || !(1..=12).contains(&month) {
        return None;
    }
    let leap = i64::from(year % 4 == 0 && year != 2100);
    let months = [31, 28 + leap, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31];
    if !(1..=months[month - 1]).contains(&day) {
        return None;
    }
    let years = (year - 1970) * 365 + (year - 1) / 4 - 1969 / 4;
    Some(years + months[..month - 1].iter().sum::<i64>() + day - 1)
}

fn numeric(c: &Captures<'_>) -> Option<i64> {
    date(c[1].parse().ok()?, c[2].parse().ok()?, c[3].parse().ok()?)
}

pub(super) fn iso(s: &str) -> Option<i64> {
    numeric(&re!(r"^([0-9]{4})-([0-9]{1,2})-([0-9]{1,2})$").captures(s)?)
}

fn english(c: &Captures<'_>, month: usize, day: usize) -> Option<i64> {
    let name = c[month].to_ascii_lowercase();
    let idx = [
        "january",
        "february",
        "march",
        "april",
        "may",
        "june",
        "july",
        "august",
        "september",
        "october",
        "november",
        "december",
    ]
    .iter()
    .position(|m| *m == name || m[..3] == name || (*m == "september" && name == "sept"))?;
    date(c[3].parse().ok()?, idx + 1, c[day].parse().ok()?)
}

pub(super) fn label(s: &str, now: i64) -> Option<i64> {
    if let Some(c) = re!(r"([0-9]{4})[-/.年]([0-9]{1,2})[-/.月]([0-9]{1,2})日?").captures(s) {
        return numeric(&c);
    }
    if let Some(c) =
        re!(r"(?:^|[^0-9])([0-9]{1,2})/([0-9]{1,2})/([0-9]{4})(?:$|[^0-9])").captures(s)
    {
        let (mut m, mut d) = (c[1].parse::<i64>().ok()?, c[2].parse::<i64>().ok()?);
        if !(1..=12).contains(&m) {
            std::mem::swap(&mut m, &mut d);
        }
        if let Some(value) = date(c[3].parse().ok()?, m as usize, d) {
            return Some(value);
        }
    }
    let month_first = re!(r"\b([A-Za-z]{3,9})\.?\s+([0-9]{1,2}),?\s+([0-9]{4})\b");
    let day_first = re!(r"\b([0-9]{1,2})\s+([A-Za-z]{3,9})\.?\s+([0-9]{4})\b");
    if let Some(value) = month_first
        .captures(s)
        .and_then(|c| english(&c, 1, 2))
        .or_else(|| day_first.captures(s).and_then(|c| english(&c, 2, 1)))
    {
        return Some(value);
    }
    let lower = s.to_ascii_lowercase();
    if ["today", "just now", "今天", "刚刚"]
        .iter()
        .any(|word| lower.contains(word))
    {
        return Some(now);
    }
    if ["yesterday", "昨天", "昨日"]
        .iter()
        .any(|word| lower.contains(word))
    {
        return now.checked_sub(1);
    }
    let c=re!(r"([0-9]+)\s*(?:(seconds?|secs?|minutes?|mins?|hours?|hrs?|秒|分钟|小时|時)|(days?|d|天|日)|(weeks?|w|周|星期|禮拜|礼拜)|(months?|mos?|个月|個月|月)|(years?|yrs?|年))").captures(&lower)?;
    let amount = c[1].parse::<i64>().ok()?;
    let scale = [0, 1, 7, 30, 365]
        .into_iter()
        .enumerate()
        .find(|(i, _)| c.get(i + 2).is_some())?
        .1;
    now.checked_sub(amount.checked_mul(scale)?)
}

fn clock() -> &'static Regex {
    re!(r"(?:([0-9]{1,2}):)?([0-5]?[0-9]):([0-5][0-9])")
}

fn millis(c: &Captures<'_>) -> Option<i64> {
    let part = |i| c.get(i).map_or(Some(0), |m| m.as_str().parse::<i64>().ok());
    part(1)?
        .checked_mul(60)?
        .checked_add(part(2)?)?
        .checked_mul(60)?
        .checked_add(part(3)?)?
        .checked_mul(1000)
}

pub(super) fn duration(s: &str) -> Option<i64> {
    if let Ok(value) = s.parse::<i64>() {
        return (value >= 0).then_some(value)?.checked_mul(1000);
    }
    let c = clock()
        .captures(s)
        .filter(|c| &c[0] == s)
        .or_else(|| re!(r"(?i)^PT(?:([0-9]+)H)?(?:([0-9]+)M)?(?:([0-9]+)S)?$").captures(s))
        .or_else(|| {
            re!(r"^(?:([0-9]+)\s*小?[時时])?(?:([0-9]+)\s*分[鐘钟]?)?(?:([0-9]+)\s*秒)?$")
                .captures(s)
        })?;
    (1..=3).any(|i| c.get(i).is_some()).then_some(())?;
    millis(&c)
}

pub(super) fn spans(s: &str) -> Option<Vec<u8>> {
    let (mut prev, mut offset, mut count) = (0, 0, 0_i32);
    let mut out = vec![0; 4];
    for c in clock().captures_iter(s) {
        let m = c.get(0)?;
        let adjacent = |b: &u8| b.is_ascii_digit() || *b == b':';
        if s.as_bytes()
            .get(m.start().wrapping_sub(1))
            .is_some_and(adjacent)
            || s.as_bytes().get(m.end()).is_some_and(adjacent)
        {
            continue;
        }
        offset += s[prev..m.start()].encode_utf16().count() as i32;
        prev = m.start();
        put_int(&mut out, offset);
        put_int(&mut out, offset + m.len() as i32);
        out.extend_from_slice(&millis(&c)?.to_be_bytes());
        count += 1;
    }
    out[..4].copy_from_slice(&count.to_be_bytes());
    Some(out)
}

#[test]
fn calendar_and_duration_boundaries() {
    assert_eq!(iso("1970-01-01"), Some(0));
    assert_eq!(iso("2000-02-29"), Some(11016));
    assert_eq!(iso("2100-02-29"), None);
    for s in [
        "05/15/2026",
        "15/05/2026",
        "May 15, 2026",
        "15 May 2026",
        "2026年5月15日",
    ] {
        assert_eq!(label(s, 0), iso("2026-05-15"));
    }
    for s in ["1:02:03", "PT1H2M3S", "1小時2分鐘3秒", "3723"] {
        assert_eq!(duration(s), Some(3723000));
    }
    assert_eq!(duration("PT"), None);
    assert_eq!(duration("61:05"), None);
}
