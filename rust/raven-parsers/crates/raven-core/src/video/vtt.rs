use crate::{put_int, put_text};

struct Cue<'a> {
    start: i64,
    end: i64,
    url: &'a str,
    rect: [i32; 4],
}

fn decimal(s: &str) -> Option<i64> {
    if !s.bytes().all(|ch| ch.is_ascii_digit()) {
        return None;
    }
    s.parse().ok()
}

fn timestamp(time: &str) -> Option<i64> {
    let (clock, subsec) = time.split_once('.')?;
    if subsec.len() != 3 {
        return None;
    }
    let (prefix, seconds) = clock.rsplit_once(':')?;
    let (hours, minutes) = match prefix.split_once(':') {
        Some((hh, mm)) if hh.len() >= 2 => (decimal(hh)?, mm),
        Some(_) => return None,
        None => (0, prefix),
    };
    if minutes.len() != 2 || seconds.len() != 2 {
        return None;
    }
    let mm = decimal(minutes)?;
    let ss = decimal(seconds)?;
    if mm > 59 || ss > 59 {
        return None;
    }
    hours
        .checked_mul(3_600_000)?
        .checked_add(mm * 60_000 + ss * 1000 + decimal(subsec)?)
}

fn cue<'a>(timing: &str, payload: &'a str) -> Option<Cue<'a>> {
    let mut fields = timing.split([' ', '\t']).filter(|s| !s.is_empty());
    let start = timestamp(fields.next()?)?;
    if fields.next()? != "-->" {
        return None;
    }
    let end = timestamp(fields.next()?)?;
    if start >= end {
        return None;
    }
    let (url, fragment) = payload.split_once("#xywh=")?;
    if url.is_empty() || url.contains('#') {
        return None;
    }
    let fragment = fragment.strip_prefix("pixel:").unwrap_or(fragment);
    let mut values = fragment.split(',');
    let mut rect = [0; 4];
    for coord in &mut rect {
        *coord = i32::try_from(decimal(values.next()?)?).ok()?;
    }
    if values.next().is_some() || rect[2] == 0 || rect[3] == 0 {
        return None;
    }
    Some(Cue {
        start,
        end,
        url,
        rect,
    })
}

pub(super) fn parse(raw: &str) -> Vec<u8> {
    let text = raw.strip_prefix('\u{feff}').unwrap_or(raw);
    let normalized;
    let text = if text.contains('\r') {
        normalized = text.replace("\r\n", "\n").replace('\r', "\n");
        &normalized
    } else {
        text
    };
    let mut lines = text.split('\n');
    let header = lines.next().unwrap_or_default();
    if header != "WEBVTT" && !header.starts_with("WEBVTT ") && !header.starts_with("WEBVTT\t") {
        return Vec::new();
    }
    for line in lines.by_ref() {
        if line.trim().is_empty() {
            break;
        }
    }
    let mut cues = Vec::new();
    while let Some(first) = lines.next() {
        let first = first.trim();
        if first.is_empty() {
            continue;
        }
        let metadata = matches!(first, "NOTE" | "STYLE" | "REGION")
            || first.starts_with("NOTE ")
            || first.starts_with("NOTE\t");
        let timing = if metadata || first.contains("-->") {
            first
        } else {
            lines.next().unwrap_or_default().trim()
        };
        if timing.is_empty() {
            continue;
        }
        let mut block = lines.by_ref().map(str::trim).take_while(|s| !s.is_empty());
        if !metadata {
            if let Some(item) = block.next().and_then(|line| cue(timing, line)) {
                cues.push(item);
            }
        }
        block.for_each(drop);
    }
    cues.sort_by_key(|item| item.start);
    let mut out = Vec::with_capacity(cues.len() * 36);
    for cue in cues {
        out.extend_from_slice(&cue.start.to_be_bytes());
        out.extend_from_slice(&cue.end.to_be_bytes());
        put_text(&mut out, cue.url);
        for n in cue.rect {
            put_int(&mut out, n);
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::wire::Reader;

    #[test]
    fn vtt_handles_bom_named_cues_mixed_line_endings_notes_and_overlap() {
        let track = "\u{feff}WEBVTT test\r\nheader\r\n\r\nNOTE skip\n01:01.000 --> 01:02.000\nx#xywh=1,2,3,4\n\n2\n01:01.234 --> 01:02.000 align:left\nsheet#xywh=pixel:1,2,3,4\nanother line\n\n00:00:01.000 --> 00:05:00.000\rfirst#xywh=0,0,4,3";
        let out = parse(track);
        let mut r = Reader(&out);
        for (start, end, url, rect) in [
            (1_000, 300_000, "first", [0, 0, 4, 3]),
            (61_234, 62_000, "sheet", [1, 2, 3, 4]),
        ] {
            assert_eq!(r.long(), Some(start));
            assert_eq!(r.long(), Some(end));
            assert_eq!(r.text(), Some(url));
            for n in rect {
                assert_eq!(r.int(), Some(n));
            }
        }
        assert_eq!(r.finish(), Some(()));
    }

    #[test]
    fn vtt_discards_invalid_timestamps_and_coordinates() {
        for time in [
            "00:60.100",
            "0:02:03.123",
            "999999999999999999:00:00.000",
            "10:10.35",
        ] {
            assert!(timestamp(time).is_none());
        }
        for rect in [
            "0,1,2,0",
            "0,0,1,1,1",
            "1,-2,3,4",
            "pixel:1,2,3,+4",
            "0,0,2147483648,4",
        ] {
            assert!(cue("00:00.000 --> 00:01.000", &format!("img#xywh={rect}")).is_none());
        }
    }
}
