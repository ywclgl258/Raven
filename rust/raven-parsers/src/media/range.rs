//! Single byte ranges for the cast relay. Unknown lengths retain open-ended ranges.
use crate::{put_int, wire::Reader};

#[derive(Debug, PartialEq)]
enum Range {
    Full,
    Unsatisfiable,
    Partial(i64, Option<i64>),
}

fn parse(header: &str, total: i64) -> Option<Range> {
    let (unit, spec) = header.trim().split_once('=')?;
    if !unit.eq_ignore_ascii_case("bytes") || spec.contains(',') {
        return None;
    }
    let (left, right) = spec.split_once('-')?;
    let (left, right) = (left.trim(), right.trim());
    if left.is_empty() {
        let suffix: i64 = right.parse().ok()?;
        if suffix <= 0 || total < 0 {
            return None;
        }
        return Some(if total == 0 {
            Range::Unsatisfiable
        } else {
            Range::Partial((total - suffix).max(0), Some(total - 1))
        });
    }
    let start: i64 = left.parse().ok()?;
    let end = if right.is_empty() {
        None
    } else {
        Some(right.parse().ok()?)
    };
    if start < 0 || end.is_some_and(|last| last < start) {
        return None;
    }
    if total < 0 {
        return Some(Range::Partial(
            start,
            end.filter(|last| last - start < i64::MAX),
        ));
    }
    if start >= total {
        return Some(Range::Unsatisfiable);
    }
    Some(Range::Partial(
        start,
        Some(end.unwrap_or(total - 1).min(total - 1)),
    ))
}

pub(super) fn run(reader: &mut Reader<'_>) -> Option<Vec<u8>> {
    let header = reader.text()?;
    let total = reader.long()?;
    // Leave non-ASCII whitespace and decimal digits to the platform's Unicode rules.
    if !header.is_ascii() {
        return None;
    }
    let mut out = Vec::new();
    match parse(header, total).unwrap_or(Range::Full) {
        Range::Full => put_int(&mut out, 0),
        Range::Unsatisfiable => put_int(&mut out, 1),
        Range::Partial(first, last) => {
            put_int(&mut out, 2);
            out.extend_from_slice(&first.to_be_bytes());
            out.extend_from_slice(&last.unwrap_or(-1).to_be_bytes());
        }
    }
    Some(out)
}

// Media3 may return the requested length even when the file ends sooner.
// Content-Length on a ranged response describes the segment, not the file.
pub(super) fn source_lengths(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let known = r.long()?;
    let opened = r.long()?;
    let position = r.long()?;
    let requested = r.long()?;
    let has_range = r.int()?;
    let header = r.text()?;
    if position < 0 || !(0..=1).contains(&has_range) || !header.is_ascii() {
        return None;
    }
    let value = if has_range == 1 {
        header.rsplit('/').next()?.trim()
    } else {
        header
    };
    let total = (known >= 0)
        .then_some(known)
        .or_else(|| value.parse::<i64>().ok().filter(|n| *n >= 0))
        .or_else(|| (opened >= 0 && position == 0 && requested < 0).then_some(opened))
        .unwrap_or(-1);
    let remaining = if total < 0 {
        -1
    } else {
        (total - position).max(0)
    };
    let available = [opened, remaining, requested]
        .into_iter()
        .filter(|n| *n >= 0)
        .min()
        .unwrap_or(-1);
    let mut out = total.to_be_bytes().to_vec();
    out.extend(available.to_be_bytes());
    Some(out)
}

pub(super) fn partial_response(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let start = r.long()?;
    let total = r.long()?;
    let length = r.long()?;
    let mime = r.text()?.split(';').next()?.trim();
    if start < 0 || !mime.is_ascii() {
        return None;
    }
    let status: i32 = if length == 0 || (total >= 0 && start >= total) {
        416
    } else if length < 0
        || start.checked_add(length).is_none()
        || mime.eq_ignore_ascii_case("application/vnd.apple.mpegurl")
        || mime.eq_ignore_ascii_case("application/x-mpegURL")
    {
        200
    } else {
        206
    };
    let mut out = status.to_be_bytes().to_vec();
    if status == 206 {
        out.extend((start + length - 1).to_be_bytes());
    }
    Some(out)
}

#[test]
fn relay_prefers_file_size_and_bounds_segments() {
    for (values, range, header, expected) in [
        ([100, 60, 70, 50], 1, "bytes 70-79/80", [100, 30]),
        ([-1, 60, 70, 50], 1, "bytes 70-79/80", [80, 10]),
        ([-1, -1, 70, 50], 1, "bytes 70-79/*", [-1, 50]),
        ([-1, 42, 0, -1], 0, "", [42, 42]),
        ([-1, -1, 90, -1], 0, "80", [80, 0]),
    ] {
        let mut packet: Vec<_> = values.into_iter().flat_map(i64::to_be_bytes).collect();
        put_int(&mut packet, range);
        crate::put_text(&mut packet, header);
        let actual = source_lengths(&mut Reader(&packet)).unwrap();
        assert_eq!(
            actual,
            expected
                .into_iter()
                .flat_map(i64::to_be_bytes)
                .collect::<Vec<_>>()
        );
    }
}

#[test]
fn relay_does_not_send_partial_playlists_or_wrapped_end_offsets() {
    for (args, mime, code) in [
        ([2, 5, 3], "audio/mp4", 206),
        ([2, -1, 3], "Application/X-MpegURL; charset=utf-8", 200),
        ([5, 5, 3], "application/vnd.apple.mpegurl", 416),
        ([i64::MAX, -1, 1], "", 200),
        ([0, -1, -1], "", 200),
    ] {
        let mut packet: Vec<_> = args.into_iter().flat_map(i64::to_be_bytes).collect();
        crate::put_text(&mut packet, mime);
        let out = partial_response(&mut Reader(&packet)).unwrap();
        let mut result = Reader(&out);
        assert_eq!(result.int(), Some(code));
        if code == 206 {
            assert_eq!(result.long(), Some(4));
        }
        result.finish().unwrap();
    }
}

#[test]
fn inclusive_end_does_not_overflow_length() {
    assert_eq!(
        parse("bytes=0-9223372036854775807", -1),
        Some(Range::Partial(0, None))
    );
    assert_eq!(
        parse("bytes=2-9223372036854775807", 5),
        Some(Range::Partial(2, Some(4)))
    );
    assert_eq!(parse("BYTES=-100", 5), Some(Range::Partial(0, Some(4))));
    assert_eq!(parse("bytes=1-", 1), Some(Range::Unsatisfiable));
    assert_eq!(parse("bytes=-1", 0), Some(Range::Unsatisfiable));
    assert!(parse("bytes=-1", -1).is_none());
    assert!(parse("bytes=1-3,5-9", 10).is_none());
    assert!(parse("bytes=4-3", 10).is_none());
    assert!(parse("bytes=9223372036854775808-", -1).is_none());
}
