//! Per-video buffering history. Rust returns a complete next state or nothing,
//! so an unsupported frame can be retried locally without duplicating an event.
use crate::{put_int, put_text, wire::Reader};

use super::flag;

pub(super) fn reduce(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let event = r.int()?;
    let now = r.long()?;
    let position = r.long()?;
    let buffering = flag(r)?;
    let startup_ms = r.long()?;
    let playback_ms = r.long()?;
    let window_ms = r.long()?;
    let max_stalls = usize::try_from(r.int()?).ok()?;
    let startup_position = r.long()?;
    let limit = r.int()?;
    let cooldown = r.long()?;
    let mut count = r.int()?;
    let mut last = r.long()?;
    let mut start = if flag(r)? { Some(r.long()?) } else { None };
    let mut history = (0..r.count()?)
        .map(|_| r.long())
        .collect::<Option<Vec<_>>>()?;
    if count < 0 || limit < 0 || cooldown < 0 || window_ms < 0 || max_stalls == 0 {
        return None;
    }
    let mut reason = "";
    let mut prune = false;
    let mut add = false;
    match event {
        0 => {
            if !buffering {
                start = None;
            } else if start.is_none() {
                start = Some(now);
                prune = true;
                add = true;
            }
        }
        1 => prune = true,
        2 => {
            if count < limit && (last == i64::MIN || now.saturating_sub(last) >= cooldown) {
                if buffering {
                    add = start.is_none();
                    start.get_or_insert(now);
                } else {
                    start = None;
                }
                prune = true;
            }
        }
        3 | 4 => {
            if event == 4 {
                count = count.saturating_add(1);
            }
            last = now;
            start = None;
            history.clear();
        }
        _ => return None,
    }
    if prune {
        let cutoff = now.saturating_sub(window_ms);
        let expired = history.iter().take_while(|&&ts| ts < cutoff).count();
        history.drain(..expired);
        if add {
            history.push(now);
        }
        if event == 2 {
            let elapsed = start.map_or(0, |ts| now.saturating_sub(ts).max(0));
            reason = if position < startup_position && elapsed >= startup_ms {
                "STARTUP_STALL"
            } else if elapsed >= playback_ms {
                "MID_PLAY_STALL"
            } else if history.len() >= max_stalls {
                "REPEATED_STALLS"
            } else {
                ""
            };
        }
    }
    let mut out = Vec::new();
    put_text(&mut out, reason);
    put_int(&mut out, count);
    out.extend(last.to_be_bytes());
    put_int(&mut out, i32::from(start.is_some()));
    if let Some(ts) = start {
        out.extend(ts.to_be_bytes());
    }
    put_int(&mut out, history.len() as i32);
    for ts in history {
        out.extend(ts.to_be_bytes());
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    // Feed the exact returned state into the next request, as StallTracker does.
    fn step(
        state: &mut Vec<u8>,
        event: i32,
        now: i64,
        position: i64,
        buffering: bool,
        expected: &str,
    ) {
        let mut data = Vec::new();
        put_int(&mut data, event);
        data.extend(now.to_be_bytes());
        data.extend(position.to_be_bytes());
        put_int(&mut data, i32::from(buffering));
        for t in [6_000_i64, 8_000, 30_000] {
            data.extend(t.to_be_bytes());
        }
        put_int(&mut data, 3);
        data.extend(5_000_i64.to_be_bytes());
        put_int(&mut data, 2);
        data.extend(20_000_i64.to_be_bytes());
        if state.is_empty() {
            put_int(&mut data, 0);
            data.extend(i64::MIN.to_be_bytes());
            put_int(&mut data, 0);
            put_int(&mut data, 0);
        } else {
            data.extend_from_slice(state);
        }
        let out = crate::media::run(716, &data).unwrap();
        let mut r = Reader(&out);
        assert_eq!(r.text(), Some(expected), "event {event} at {now}");
        *state = r.0.to_vec();
    }

    #[test]
    fn thresholds_distinguish_startup_playback_and_distinct_stalls() {
        let mut state = Vec::new();
        step(&mut state, 0, 0, 0, true, "");
        step(&mut state, 0, 100, 0, true, "");
        step(&mut state, 2, 5_999, 4_999, true, "");
        step(&mut state, 2, 6_000, 4_999, true, "STARTUP_STALL");
        step(&mut state, 2, 7_999, 5_000, true, "");
        step(&mut state, 2, 8_000, 5_000, true, "MID_PLAY_STALL");
        for (now, reason) in [(30_000, "REPEATED_STALLS"), (30_001, "")] {
            state.clear();
            for start in [0, 15_000] {
                step(&mut state, 0, start, 0, true, "");
                step(&mut state, 0, start + 1, 0, false, "");
            }
            step(&mut state, 2, now, 0, true, reason);
        }
    }

    #[test]
    fn prompt_only_cools_down_and_two_confirmations_exhaust_recovery() {
        let mut state = Vec::new();
        step(&mut state, 3, 0, 0, false, "");
        for base in [0, 20_000] {
            step(&mut state, 0, base + 1, 0, true, "");
            step(&mut state, 2, base + 19_999, 0, true, "");
            step(&mut state, 2, base + 20_000, 0, true, "STARTUP_STALL");
            step(&mut state, 4, base + 20_000, 0, false, "");
        }
        let mut r = Reader(&state);
        assert_eq!(
            (r.int(), r.long(), r.int(), r.int()),
            (Some(2), Some(40_000), Some(0), Some(0))
        );
        step(&mut state, 0, 40_001, 0, true, "");
        let exhausted = state.clone();
        for now in [60_000, 90_000, i64::MAX] {
            step(&mut state, 2, now, 0, true, "");
            assert_eq!(state, exhausted);
        }
    }

    #[test]
    fn waiting_for_cooldown_does_not_create_a_phantom_buffer_event() {
        let mut data = Vec::new();
        put_int(&mut data, 2);
        for t in [25_000_i64, 100] {
            data.extend(t.to_be_bytes());
        }
        put_int(&mut data, 1);
        for t in [6_000_i64, 8_000, 30_000] {
            data.extend(t.to_be_bytes());
        }
        put_int(&mut data, 3);
        data.extend(5_000_i64.to_be_bytes());
        put_int(&mut data, 2);
        data.extend(20_000_i64.to_be_bytes());
        put_int(&mut data, 1);
        data.extend(6_000_i64.to_be_bytes());
        put_int(&mut data, 0);
        put_int(&mut data, 0);
        let out = crate::media::run(716, &data).unwrap();
        let mut r = Reader(&out);
        assert_eq!(
            (r.text(), r.int(), r.long(), r.int(), r.int()),
            (Some(""), Some(1), Some(6000), Some(0), Some(0))
        );
        assert!(r.finish().is_some());
        data.pop();
        assert!(crate::media::run(716, &data).is_none());
    }
}
