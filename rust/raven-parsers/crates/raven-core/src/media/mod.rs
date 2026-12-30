//! Testable decisions for playback, download scheduling and HLS manifests.
//! Cast sessions own short-lived listener handles until the host closes them.
pub(crate) mod archive_import;
mod audio_playback;
mod audio_transfer;
mod cast_discovery;
mod cast_protocol;
mod cast_relay;
#[cfg(test)]
mod cast_tests;
mod cbz;
mod dlsite;
mod download_batch;
#[cfg(test)]
mod download_execution_tests;
mod download_failure;
mod download_filter;
mod download_schedule;
mod download_sort;
mod duplicate_scanner;
mod file_download;
#[cfg(feature = "sqlite")]
pub(crate) mod file_execution;
pub(crate) mod file_slots;
mod gallery_download;
mod image_probe;
pub mod image_structure;
mod library_rules;
pub mod lifecycle;
mod local_catalog;
mod novel_rules;
pub(crate) mod page_schedule;
#[cfg(test)]
mod page_schedule_tests;
mod playback_recovery;
mod player_rules;
mod range;
mod service;
mod stall;
mod stream;
pub mod unscramble;
pub mod video_download;
use crate::{
    put_int, put_text,
    wire::{indices, Reader},
};
use regex::Regex;
use std::{collections::HashSet, sync::LazyLock};

pub fn run(kind: i32, data: &[u8]) -> Option<Vec<u8>> {
    let mut r = Reader(data);
    let out = match kind {
        700 => return manifest(std::str::from_utf8(data).ok()?),
        701 => {
            let mut seen = HashSet::new();
            indices(
                r.strings()?
                    .into_iter()
                    .enumerate()
                    .filter_map(|(idx, id)| seen.insert(id).then_some(idx)),
            )
        }
        702 => mutation(&mut r)?,
        703 => retry(&mut r)?.to_be_bytes().to_vec(),
        704 => download_order(&mut r)?,
        705 => stream::run(&mut r)?,
        706 => download_sort::sorted(&mut r)?,
        707 => download_filter::project(&mut r)?,
        708 => range::run(&mut r)?,
        709 => range::source_lengths(&mut r)?,
        710 => range::partial_response(&mut r)?,
        711 => video_download::schedule(&mut r)?,
        712 => video_download::project(&mut r)?,
        713 => gallery_download::plan(&mut r)?,
        714 => gallery_download::transition(&mut r)?,
        715 => download_batch::select(&mut r)?,
        716 => stall::reduce(&mut r)?,
        717 => audio_playback::sample(&mut r)?,
        718 => audio_playback::sleep(&mut r)?,
        719 => service::decide(&mut r)?,
        720 => download_failure::classify(&mut r)?,
        721 => file_download::manifest(&mut r)?,
        722 => file_download::inspect(&mut r)?,
        724 => gallery_download::worker(&mut r)?,
        725 => lifecycle::notification(&mut r)?,
        726 => dlsite::detail(&mut r)?,
        727 => service::schedule(&mut r)?,
        728 => playback_recovery::run(&mut r)?,
        729 => file_download::restore(&mut r)?,
        730 => stream::refresh(&mut r)?,
        731 => player_rules::run(&mut r)?,
        732 => novel_rules::run(&mut r)?,
        733 => library_rules::run(&mut r)?,
        740 => return duplicate_scanner::run(Reader(data)),
        741 => return cbz::run(Reader(data)),
        742 => return cast_protocol::run(Reader(data)),
        743 => return image_probe::run(Reader(data)),
        744 => unscramble::run(&mut r)?,
        745..=747 => return archive_import::run(kind, Reader(data)),
        748 => return local_catalog::scan(r),
        749 => return local_catalog::audit(r),
        820..=824 => return cast_relay::run(kind, r),
        827..=831 => return cast_discovery::run(kind, r),
        850 => file_download::scan(&mut r)?,
        851..=852 => return audio_transfer::run(kind, r),
        853..=855 | 857 | 859 => return crate::orchestration::run(kind, data),
        856 => page_schedule::reader(&mut r)?,
        858 => download_schedule::run(&mut r)?,
        _ => return None,
    };
    r.finish()?;
    Some(out)
}

pub fn flag(r: &mut Reader<'_>) -> Option<bool> {
    match r.int()? {
        0 => Some(false),
        1 => Some(true),
        _ => None,
    }
}

// Map the entire permutation and cursor in one operation. A negative destination
// denotes removal, in which case the next item takes the place of a removed head.
fn mutation(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let size = r.int()?;
    let current = r.int()?;
    let from = r.int()?;
    let to = r.int()?;
    if !(1..=50000).contains(&size)
        || !(0..size).contains(&current)
        || !(0..size).contains(&from)
        || !(-1..size).contains(&to)
    {
        return None;
    }
    let mut order: Vec<_> = (0..size as usize).collect();
    let moved = order.remove(from as usize);
    if to >= 0 {
        order.insert(to as usize, moved);
    }
    let head = order
        .iter()
        .position(|&i| i == current as usize)
        .map(|i| i as i32)
        .unwrap_or(current.min(order.len() as i32 - 1));
    let mut out = head.to_be_bytes().to_vec();
    out.extend(indices(order));
    Some(out)
}

// -1 stops immediately, -2 persists a deferred retry. A server deadline always
// takes precedence over the exponential delay, even on the last attempt.
fn retry(r: &mut Reader<'_>) -> Option<i64> {
    let attempt = r.int()?;
    let max = r.int()?;
    let allowed = r.int()? != 0;
    let now = r.long()?;
    let limit = r.long()?;
    let deadline = if r.int()? != 0 { Some(r.long()?) } else { None };
    Some(
        match download_failure::retry(attempt, max, allowed, now, limit, deadline) {
            download_failure::Retry::Stop => -1,
            download_failure::Retry::Defer => -2,
            download_failure::Retry::Inline { wait, .. } => wait,
        },
    )
}

type DownloadKey<'a> = (usize, i32, i64, Option<&'a str>);

fn compare_downloads(a: &DownloadKey<'_>, b: &DownloadKey<'_>) -> std::cmp::Ordering {
    b.1.cmp(&a.1)
        .then_with(|| a.2.cmp(&b.2))
        .then_with(|| match (a.3, b.3) {
            (Some(x), Some(y)) => x.encode_utf16().cmp(y.encode_utf16()),
            _ => a.3.cmp(&b.3),
        })
}

fn download_order(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let mut rows = Vec::new();
    for i in 0..r.count()? {
        let priority = r.int()?;
        let created = r.long()?;
        let key = if r.int()? != 0 { Some(r.text()?) } else { None };
        rows.push((i, priority, created, key));
    }
    rows.sort_by(compare_downloads);
    Some(indices(rows.into_iter().map(|r| r.0)))
}

// Each record pairs literal text with one child. URI validation, resolution and
// proxy registration happen after decoding the *entire* plan. Never replay a callback.
fn child(out: &mut Vec<u8>, literal: &mut String, uri: &str, playlist: bool) -> Option<()> {
    let size = out.len().checked_add(literal.len() + uri.len() + 12)?;
    if size > crate::MAX_BYTES {
        return None;
    }
    put_text(out, literal);
    literal.clear();
    put_int(out, if playlist { 2 } else { 1 });
    put_text(out, uri);
    Some(())
}
fn manifest(raw: &str) -> Option<Vec<u8>> {
    static ATTR: LazyLock<Regex> = LazyLock::new(|| Regex::new(r#"[,:]URI="([^"]*)""#).unwrap());
    let mut out = Vec::new();
    let mut literal = String::new();
    let mut variant = false;
    let lines = raw
        .strip_prefix('\u{feff}')
        .unwrap_or(raw)
        .replace("\r\n", "\n");
    for raw_line in lines.split(['\r', '\n']) {
        let line = raw_line.trim_matches(|c: char| {
            (c.is_whitespace() && c != '\u{85}') || ('\u{1c}'..='\u{1f}').contains(&c)
        });
        if line.starts_with("#EXT-X-CONTENT-STEERING:") {
            continue;
        }
        if !line.is_empty() && !line.starts_with('#') {
            child(&mut out, &mut literal, line, variant)?;
            variant = false;
        } else if line.starts_with("#EXT-X-") {
            let tag = line.split(':').next()?;
            variant |= tag == "#EXT-X-STREAM-INF";
            let playlist = matches!(
                tag,
                "#EXT-X-MEDIA"
                    | "#EXT-X-I-FRAME-STREAM-INF"
                    | "#EXT-X-IMAGE-STREAM-INF"
                    | "#EXT-X-RENDITION-REPORT"
            );
            let mut start = 0;
            for cap in ATTR.captures_iter(line) {
                let uri = cap.get(1)?;
                if uri
                    .as_str()
                    .get(..5)
                    .is_some_and(|p| p.eq_ignore_ascii_case("data:"))
                {
                    continue;
                }
                literal.push_str(&line[start..uri.start()]);
                child(&mut out, &mut literal, uri.as_str(), playlist)?;
                start = uri.end();
            }
            literal.push_str(&line[start..]);
        } else {
            literal.push_str(line);
        }
        literal.push('\n');
    }
    put_text(&mut out, &literal);
    put_int(&mut out, 0);
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn queue_deduplicates_above_fifty_thousand_before_store_limit() {
        let mut input = Vec::new();
        put_int(&mut input, 50_001);
        for i in 0..=50_000 {
            put_text(&mut input, &format!("{:038}", i % 50_000));
        }
        assert!(input.len() > 2 << 20);
        assert_eq!(run(701, &input), Some(indices(0..50_000)));
    }

    #[test]
    fn move_and_remove_keep_current_identity() {
        for (request, expected) in [
            ([4, 2, 0, 3], [1, 4, 1, 2, 3, 0]),
            ([4, 2, 3, 1], [3, 4, 0, 3, 1, 2]),
        ] {
            let data = request
                .into_iter()
                .flat_map(i32::to_be_bytes)
                .collect::<Vec<_>>();
            assert_eq!(
                run(702, &data).unwrap(),
                expected
                    .into_iter()
                    .flat_map(i32::to_be_bytes)
                    .collect::<Vec<_>>()
            );
        }
        let data = [2, 1, 1, -1]
            .into_iter()
            .flat_map(i32::to_be_bytes)
            .collect::<Vec<_>>();
        assert_eq!(
            run(702, &data).unwrap(),
            [0, 1, 0]
                .into_iter()
                .flat_map(i32::to_be_bytes)
                .collect::<Vec<_>>()
        );
    }
    #[test]
    fn retry_deadlines_take_precedence_and_do_not_overflow() {
        for (attempt, allowed, target, expected) in [
            (3, 1, 30002, -2_i64),
            (2, 1, 30001, 30000),
            (1, 0, i64::MAX, -1),
            (1, 1, i64::MIN, 0),
            (3, 1, 10, -1),
        ] {
            let mut data = Vec::new();
            for n in [attempt, 3, allowed] {
                put_int(&mut data, n)
            }
            for n in [1_i64, 30000] {
                data.extend(n.to_be_bytes())
            }
            put_int(&mut data, 1);
            data.extend(target.to_be_bytes());
            assert_eq!(run(703, &data), Some(expected.to_be_bytes().to_vec()));
        }
    }
    #[test]
    fn hls_preserves_inline_data_and_playlist_roles() {
        let data="\u{feff}#EXTM3U\r\n#EXT-X-CONTENT-STEERING:SERVER-URI=\"remote\"\r#EXT-X-STREAM-INF:ID=1\n  list \n#EXT-X-MEDIA:URI=\"a\",URI=\"DATA:b\"\nseg\n";
        let result = manifest(data).unwrap();
        let mut r = Reader(&result);
        for (text, role, uri) in [
            ("#EXTM3U\n#EXT-X-STREAM-INF:ID=1\n", 2, "list"),
            ("\n#EXT-X-MEDIA:URI=\"", 2, "a"),
            ("\",URI=\"DATA:b\"\n", 1, "seg"),
        ] {
            assert_eq!(
                (r.text(), r.int(), r.text()),
                (Some(text), Some(role), Some(uri))
            );
        }
        assert_eq!((r.text(), r.int()), (Some("\n\n"), Some(0)));
        r.finish().unwrap();
    }
}

#[test]
fn strip_geometry_matches_the_android_canvas_and_rejects_bad_sizes() {
    let mut request = Vec::new();
    for n in [1, 103, 4] {
        put_int(&mut request, n);
    }
    let out = run(744, &request).unwrap();
    let mut result = Reader(&out);
    for n in [4, 75, 0, 28, 50, 28, 25, 25, 53, 25, 0, 78, 25] {
        assert_eq!(result.int(), Some(n));
    }
    assert!(result.finish().is_some());
    request[11] = 1;
    assert!(run(744, &request).is_none());
}
