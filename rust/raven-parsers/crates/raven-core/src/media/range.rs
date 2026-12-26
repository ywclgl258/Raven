//! Single byte ranges for the cast relay. Unknown lengths retain open-ended ranges.
use crate::{put_int, wire::Reader};

#[derive(Debug, PartialEq)]
pub(super) enum Range {
    Full,
    Unsatisfiable,
    Partial(i64, Option<i64>),
}

fn trim(value: &str) -> &str {
    // Kotlin Char.isWhitespace includes the JVM separators but excludes NEL.
    value.trim_matches(|c: char| {
        matches!(c, '\u{1c}'..='\u{1f}') || (c != '\u{85}' && c.is_whitespace())
    })
}

fn matches_ascii(value: &str, expected: &str) -> bool {
    if value.is_ascii() {
        return value.eq_ignore_ascii_case(expected);
    }
    // The non-ASCII simple case equivalents of ASCII letters on the JVM.
    value
        .chars()
        .map(|c| match c {
            'İ' | 'ı' => 'i',
            'ſ' => 's',
            'K' => 'k',
            _ => c.to_ascii_lowercase(),
        })
        .eq(expected.chars())
}

fn decimal(value: &str) -> Option<i64> {
    if value.is_ascii() {
        return value.parse().ok();
    }
    // Kotlin toLongOrNull reads individual UTF-16 chars. Each BMP decimal
    // block contains ten consecutive digits, including ASCII in mixed runs.
    const ZEROS: &[u32] = &[
        0x30, 0x660, 0x6f0, 0x7c0, 0x966, 0x9e6, 0xa66, 0xae6, 0xb66, 0xbe6, 0xc66, 0xce6, 0xd66,
        0xde6, 0xe50, 0xed0, 0xf20, 0x1040, 0x1090, 0x17e0, 0x1810, 0x1946, 0x19d0, 0x1a80, 0x1a90,
        0x1b50, 0x1bb0, 0x1c40, 0x1c50, 0xa620, 0xa8d0, 0xa900, 0xa9d0, 0xa9f0, 0xaa50, 0xabf0,
        0xff10,
    ];
    let digits = value.strip_prefix(['+', '-']).unwrap_or(value);
    let number = digits.chars().try_fold(0_i64, |n, c| {
        let code = c as u32;
        let zero = ZEROS.partition_point(|&base| base <= code).checked_sub(1)?;
        let digit = code - ZEROS[zero];
        if digit >= 10 {
            return None;
        }
        n.checked_mul(10)?.checked_add(i64::from(digit))
    })?;
    Some(if value.starts_with('-') {
        -number
    } else {
        number
    })
}

pub(super) fn parse(header: &str, total: i64) -> Option<Range> {
    let (unit, spec) = trim(header).split_once('=')?;
    if !matches_ascii(unit, "bytes") || spec.contains(',') {
        return None;
    }
    let (left, right) = spec.split_once('-')?;
    let (left, right) = (trim(left), trim(right));
    if left.is_empty() {
        let suffix = decimal(right)?;
        if suffix <= 0 || total < 0 {
            return None;
        }
        return Some(if total == 0 {
            Range::Unsatisfiable
        } else {
            Range::Partial((total - suffix).max(0), Some(total - 1))
        });
    }
    let start = decimal(left)?;
    let end = if right.is_empty() {
        None
    } else {
        Some(decimal(right)?)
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
    if position < 0 || !(0..=1).contains(&has_range) {
        return None;
    }
    let value = if has_range == 1 {
        trim(header.rsplit('/').next()?)
    } else {
        header
    };
    let total = (known >= 0)
        .then_some(known)
        .or_else(|| decimal(value).filter(|n| *n >= 0))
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
    let mime = r.text()?;
    if start < 0 {
        return None;
    }
    let status = segment_status(start, total, length, mime);
    let mut out = status.to_be_bytes().to_vec();
    if status == 206 {
        out.extend((start + length - 1).to_be_bytes());
    }
    Some(out)
}

pub(super) fn segment_status(start: i64, total: i64, length: i64, content_type: &str) -> i32 {
    let mime = trim(content_type.split(';').next().unwrap_or_default());
    if length == 0 || (total >= 0 && start >= total) {
        416
    } else if length < 0
        || start.checked_add(length).is_none()
        || matches_ascii(mime, "application/vnd.apple.mpegurl")
        || matches_ascii(mime, "application/x-mpegurl")
    {
        200
    } else {
        206
    }
}

#[test]
fn unicode_ranges_are_parsed_or_ignored_in_the_native_frame() {
    for (header, expected) in [
        ("byteſ=\u{1c}+٢\u{a0}-　７", Some((2_i64, 7_i64))),
        ("bytes=-３", Some((7, 9))),
        ("bytes=𝟙-3", None),
        ("bytes=1-\u{85}2", None),
        ("bytes=９223372036854775808-", None),
        ("bytes=一-二", None),
    ] {
        let mut req = Vec::new();
        crate::put_text(&mut req, header);
        req.extend(10_i64.to_be_bytes());
        let out = run(&mut Reader(&req)).unwrap();
        let mut r = Reader(&out);
        if let Some((start, end)) = expected {
            assert_eq!(r.int(), Some(2));
            assert_eq!(r.long(), Some(start));
            assert_eq!(r.long(), Some(end));
        } else {
            assert_eq!(r.int(), Some(0));
        }
        r.finish().unwrap();
    }
}

#[test]
fn relay_prefers_file_size_and_bounds_segments() {
    for (values, range, header, expected) in [
        ([100, 60, 70, 50], 1, "bytes 70-79/80", [100, 30]),
        ([-1, 60, 70, 50], 1, "bytes 70-79/80", [80, 10]),
        ([-1, -1, 70, 50], 1, "bytes 70-79/*", [-1, 50]),
        ([-1, 42, 0, -1], 0, "", [42, 42]),
        ([-1, -1, 90, -1], 0, "80", [80, 0]),
        ([-1, -1, 70, -1], 1, "字节/　٨0\u{1f}", [80, 10]),
        ([-1, -1, 70, -1], 0, "８０", [80, 10]),
        ([-1, -1, 70, -1], 0, " ８０", [-1, -1]),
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
        ([2, 5, 3], "视频/mp4", 206),
        ([2, 5, 3], "　APPLİCATION/X-MpegURL\u{1c}; 名称", 200),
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
