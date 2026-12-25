//! Normalize progress before writes and rank continue items without user or media identifiers.
use crate::{
    put_int,
    wire::{indices, Reader},
};
use std::cmp::Reverse;

fn flag(r: &mut Reader<'_>) -> Option<bool> {
    match r.int()? {
        0 => Some(false),
        1 => Some(true),
        _ => None,
    }
}

struct Watch {
    pos: i64,
    duration: i64,
    complete: bool,
    audio: bool,
}
impl Watch {
    fn read(r: &mut Reader<'_>) -> Option<Self> {
        Some(Self {
            pos: r.long()?.max(0),
            duration: r.long()?.max(0),
            complete: flag(r)?,
            audio: flag(r)?,
        })
    }
    fn done(&self) -> bool {
        let end = if self.duration <= 40_000 {
            self.duration
        } else {
            self.duration - 20_000
        };
        self.complete || (!self.audio && end > 0 && self.pos >= end)
    }
}

struct Reading {
    page: i32,
    total: i32,
    complete: bool,
}
impl Reading {
    fn read(r: &mut Reader<'_>) -> Option<Self> {
        Some(Self {
            page: r.int()?,
            total: r.int()?.max(0),
            complete: flag(r)?,
        })
    }
    fn done(&self) -> bool {
        self.complete || self.total > 0 && self.page >= self.total
    }
}

fn timeline(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let mut rows = Vec::new();
    let watches = r.count()?;
    for i in 0..watches {
        let w = Watch::read(&mut r)?;
        let updated = r.long()?;
        if w.pos > 0 && !w.done() {
            rows.push((Reverse(updated), i));
        }
    }
    for i in 0..r.count()? {
        let v = Reading::read(&mut r)?;
        let serial = flag(&mut r)?;
        let updated = r.long()?;
        if (v.page > 0 || v.complete) && (serial || !v.done()) {
            rows.push((Reverse(updated), watches + i));
        }
    }
    r.finish()?;
    // Original index is the tie-breaker. Watches precede books at equal timestamps.
    rows.sort_unstable();
    Some(indices(rows.into_iter().map(|(_, i)| i)))
}

pub fn run(op: i32, data: &[u8]) -> Option<Vec<u8>> {
    let mut r = Reader(data);
    if op == 55 {
        return timeline(r);
    }
    let mut out = Vec::new();
    for _ in 0..r.count()? {
        match op {
            53 => {
                let w = Watch::read(&mut r)?;
                out.extend(w.pos.to_be_bytes());
                out.extend(w.duration.to_be_bytes());
                put_int(&mut out, i32::from(w.done()));
            }
            54 => {
                let mut v = Reading::read(&mut r)?;
                v.page = if v.total > 0 {
                    v.page.clamp(1, v.total)
                } else {
                    v.page.max(1)
                };
                put_int(&mut out, v.page);
                put_int(&mut out, v.total);
                put_int(&mut out, i32::from(v.done()));
            }
            _ => return None,
        }
    }
    r.finish()?;
    Some(out)
}

#[test]
fn only_long_videos_receive_grace_and_audio_uses_recorded_completion() {
    for (pos, duration, audio, done) in [
        (39_999, 40_000, false, false),
        (20_001, 40_001, false, true),
        (40_001, 40_001, true, false),
        (50, 0, false, false),
    ] {
        assert_eq!(
            Watch {
                pos,
                duration,
                audio,
                complete: false
            }
            .done(),
            done
        );
    }
    assert_eq!(run(55, &[0; 7]), None);
}
