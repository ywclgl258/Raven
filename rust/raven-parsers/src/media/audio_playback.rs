//! A single numeric projection for both player callbacks and position polls.
//! Metadata, playback tokens, privacy checks and history writes stay on the host.
use super::flag;
use crate::{put_int, wire::Reader};

const BUFFERING: i32 = 2;
const ENDED: i32 = 4;

pub(super) fn sample(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let tracks = r.int()?;
    if tracks < 1 {
        return None;
    }
    let track = r.int()?.clamp(0, tracks - 1);
    let position = r.long()?.max(0);
    let duration = r.long()?.max(0);
    let status = r.int()?;
    let ready = flag(r)?;
    let playing = flag(r)?;
    let force = flag(r)?;
    let throttled = if flag(r)? {
        let prev_track = r.int()?;
        let prev_position = r.long()?;
        let prev_duration = r.long()?;
        track == prev_track
            && duration == prev_duration
            && (position == prev_position || playing && position.abs_diff(prev_position) < 3_000)
    } else {
        false
    };
    let buffering = ready && status == BUFFERING;
    let write = (track != 0 || position > 0) && (force || !throttled);
    // Labels are optional. Only the last stream in the actual queue can finish a work.
    let completed =
        track == tracks - 1 && duration > 0 && position >= (duration as f64 * 0.95) as i64;
    let mut out = Vec::with_capacity(36);
    put_int(&mut out, track);
    out.extend(position.to_be_bytes());
    out.extend(duration.to_be_bytes());
    put_int(&mut out, i32::from(buffering));
    put_int(&mut out, i32::from(status == ENDED));
    put_int(&mut out, if playing || buffering { 500 } else { 0 });
    put_int(
        &mut out,
        if !write {
            0
        } else if completed {
            2
        } else {
            1
        },
    );
    Some(out)
}

// Compute the next wake-up or the complete final fade in one transaction.
// Transition reasons 0 and 1 are Media3 repeat and automatic advancement.
pub(super) fn sleep(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let event = r.int()?;
    let argument = r.int()?;
    let after_track = flag(r)?;
    let now = r.long()?;
    let deadline = r.long()?;
    let min_minutes = r.int()?;
    let max_minutes = r.int()?;
    if now < 0 || min_minutes < 1 || max_minutes < min_minutes {
        return None;
    }
    let mut out = Vec::new();
    match event {
        0 | 1 => {
            let remaining = if event == 0 {
                if !(min_minutes..=max_minutes).contains(&argument) {
                    return Some(0_i32.to_be_bytes().to_vec());
                }
                i64::from(argument) * 60_000
            } else {
                deadline.saturating_sub(now)
            };
            if remaining <= 0 {
                put_int(&mut out, 1);
            } else if remaining > 10_000 {
                put_int(&mut out, 3);
                out.extend(remaining.to_be_bytes());
                // Wake exactly at the fade boundary when a delayed tick crossed a second.
                put_int(&mut out, (remaining - 10_000).min(1_000) as i32);
            } else {
                put_int(&mut out, 4);
                out.extend(remaining.to_be_bytes());
                let steps = (remaining as i32 / 250).max(1);
                put_int(&mut out, steps);
                for step in 1..=steps {
                    let level = 1.0_f32 - step as f32 / steps as f32;
                    out.extend(level.to_be_bytes());
                    let current = remaining as i32 * step / steps;
                    let previous = remaining as i32 * (step - 1) / steps;
                    put_int(&mut out, current - previous);
                }
            }
        }
        2 => put_int(
            &mut out,
            i32::from(after_track && matches!(argument, 0 | 1)),
        ),
        3 => put_int(
            &mut out,
            if after_track && argument == ENDED {
                2
            } else {
                0
            },
        ),
        _ => return None,
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    // Media3 supplies playWhenReady/isPlaying after handling focus and noisy routes.
    fn tick(
        track: i32,
        position: i64,
        status: i32,
        ready: bool,
        playing: bool,
    ) -> (i32, i64, [i32; 4]) {
        let mut frame = Vec::new();
        put_int(&mut frame, 2);
        put_int(&mut frame, track);
        frame.extend(position.to_be_bytes());
        frame.extend(100_000_i64.to_be_bytes());
        // Last persisted sample was track zero at 10 seconds.
        for field in [status, i32::from(ready), i32::from(playing), 0, 1, 0] {
            put_int(&mut frame, field);
        }
        frame.extend(10_000_i64.to_be_bytes());
        frame.extend(100_000_i64.to_be_bytes());
        let out = crate::media::run(717, &frame).unwrap();
        let mut r = Reader(&out);
        let index = r.int().unwrap();
        let position = r.long().unwrap();
        assert_eq!(r.long(), Some(100_000));
        let flags = std::array::from_fn(|_| r.int().unwrap());
        assert!(r.finish().is_some());
        (index, position, flags)
    }

    #[test]
    fn focus_and_noisy_snapshots_control_polling_and_duplicate_saves() {
        // Permanent loss, unplug and explicit pause clear playWhenReady.
        assert_eq!(tick(0, 10_001, BUFFERING, false, false).2, [0, 0, 0, 1]);
        assert_eq!(tick(0, 10_000, 3, false, false).2, [0, 0, 0, 0]);
        // Transient suppression preserves intent. Ducking and regain keep polling.
        assert_eq!(tick(0, 10_001, 3, true, false).2, [0, 0, 0, 1]);
        assert_eq!(tick(0, 10_001, BUFFERING, true, false).2, [1, 0, 500, 1]);
        assert_eq!(tick(0, 10_001, 3, true, true).2, [0, 0, 500, 0]);
        assert_eq!(tick(0, 13_000, 3, true, true).2, [0, 0, 500, 1]);
    }

    #[test]
    fn transport_snapshots_preserve_queue_edges_seek_and_completion() {
        assert_eq!(tick(-1, -1, 3, false, false), (0, 0, [0, 0, 0, 0]));
        assert_eq!(tick(0, 7_000, 3, true, true), (0, 7_000, [0, 0, 500, 1]));
        assert_eq!(tick(0, 100_000, ENDED, true, false).2, [0, 1, 0, 1]);
        assert_eq!(tick(1, 0, 3, true, true), (1, 0, [0, 0, 500, 1]));
        assert_eq!(tick(1, 94_999, 3, false, false).2, [0, 0, 0, 1]);
        assert_eq!(
            tick(2, 95_000, ENDED, true, false),
            (1, 95_000, [0, 1, 0, 2])
        );
        assert!(crate::media::run(717, &0_i32.to_be_bytes()).is_none());
    }

    #[test]
    fn a_late_timer_tick_preserves_the_entire_remaining_fade() {
        let mut data = Vec::new();
        for field in [1, 0, 0] {
            put_int(&mut data, field);
        }
        data.extend(10_001_i64.to_be_bytes());
        data.extend(20_000_i64.to_be_bytes());
        put_int(&mut data, 1);
        put_int(&mut data, 180);
        let out = crate::media::run(718, &data).unwrap();
        let mut r = Reader(&out);
        assert_eq!((r.int(), r.long()), (Some(4), Some(9999)));
        let (mut total, mut level) = (0, 1.0);
        for _ in 0..r.count().unwrap() {
            let next = f32::from_bits(r.int().unwrap() as u32);
            assert!(next < level);
            level = next;
            total += r.int().unwrap();
        }
        assert_eq!((total, level), (9999, 0.0));
        assert!(r.finish().is_some());
        data.pop();
        assert_eq!(crate::media::run(718, &data), None);
    }

    #[test]
    fn forced_saves_preserve_track_boundaries_and_final_completion() {
        for (track, position, force, history) in [
            (0, 0_i64, 1, 0),
            (0, 95_000, 1, 1),
            (1, 0, 0, 1),
            (1, 94_999, 0, 0),
            (1, 95_000, 1, 2),
            (1, 96_000, 0, 2),
        ] {
            let mut frame = Vec::new();
            put_int(&mut frame, 2);
            put_int(&mut frame, track);
            frame.extend(position.to_be_bytes());
            frame.extend(100_000_i64.to_be_bytes());
            for field in [3, 1, 1, force, 1, 1] {
                put_int(&mut frame, field);
            }
            frame.extend(93_000_i64.to_be_bytes());
            frame.extend(100_000_i64.to_be_bytes());
            let out = crate::media::run(717, &frame).unwrap();
            let mut result = Reader(&out[28..]);
            assert_eq!((result.int(), result.int()), (Some(500), Some(history)));
            frame.push(0);
            assert_eq!(crate::media::run(717, &frame), None);
        }
    }
}
